package com.jkbootup.queue.log;

import com.jkbootup.queue.record.Batch;
import com.jkbootup.queue.record.CorruptBatchException;
import com.jkbootup.queue.record.Message;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The append-only log of one partition: a directory of segments. One writer at a time, any number of readers without a lock.
 *
 * <p>Rules that everything above relies on:
 * <ul>
 *   <li>offsets only grow, and a batch that was appended is never changed in place;</li>
 *   <li>after {@link #open} the log holds a prefix of what was written: whole, correct batches, then nothing;</li>
 *   <li>at most the last segment has to be scanned to establish that, so restart time does not depend on the size of the log.</li>
 * </ul>
 */
public final class PartitionLog implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(PartitionLog.class);

    /** Result of an append on the leader. A duplicate carries the offsets that the first copy received. */
    public record Appended(long baseOffset, long lastOffset, boolean duplicate) {}

    public record EpochEnd(int epoch, long endOffset) {}

    /** What {@link #open} had to repair. */
    public record Recovery(long bytesCut, int segmentsScanned, int segmentsTrusted) {}

    public static final class OutOfOrderSequenceException extends RuntimeException {
        OutOfOrderSequenceException(int expected, int got) {
            super("expected sequence " + expected + ", got " + got);
        }
    }

    private final Path dir;
    private final LogConfig config;
    private final Clock clock;
    private final ReentrantLock writer = new ReentrantLock();
    private final ReentrantLock flusher = new ReentrantLock();
    private final ConcurrentSkipListMap<Long, Segment> segments = new ConcurrentSkipListMap<>();
    private final ProducerStates producers = new ProducerStates();
    private final LeaderEpochs epochs;
    private volatile long end;
    private volatile long flushed;
    private Recovery recovery;
    private long compactedUpTo = -1;

    private PartitionLog(Path dir, LogConfig config, Clock clock) throws IOException {
        this.dir = dir;
        this.config = config;
        this.clock = clock;
        Files.createDirectories(dir);
        this.epochs = new LeaderEpochs(dir.resolve("epochs"));
    }

    public static PartitionLog open(Path dir, LogConfig config, Clock clock) {
        try {
            var out = new PartitionLog(dir, config, clock);
            out.recover();
            return out;
        } catch (IOException e) {
            throw new StorageException("opening " + dir, e);
        }
    }

    // ---------- recovery ----------

    private void recover() throws IOException {
        List<Path> files = new ArrayList<>();
        try (var list = Files.list(dir)) {
            for (Path p : (Iterable<Path>) list::iterator) {
                String name = p.getFileName().toString();
                if (name.endsWith(".tmp") || name.endsWith(".cleaned")) Files.delete(p);      // half-made files of a crash
                else if (name.endsWith(".log")) files.add(p);
            }
        }
        files.sort(null);
        long cut = 0;
        int scanned = 0, trusted = 0;
        boolean damaged = false, snapshotUsed = false;
        long next = -1;
        var later = new ArrayList<Segment>();
        for (Path p : files) {
            Segment s = Segment.open(p, config.indexInterval(), clock.millis());
            if (damaged || s.base < next) {                 // behind a hole, or already merged into the segment before by compaction
                log.warn("dropping segment {} ({})", p.getFileName(), damaged ? "behind a damaged one" : "left over from compaction");
                s.delete();
                continue;
            }
            if (s.loadSealed()) trusted++;
            else {
                scanned++;
                long lost = s.recover(b -> { });
                cut += lost;
                if (lost > 0) {
                    log.warn("cut {} bytes of a torn or damaged tail from {}", lost, p.getFileName());
                    damaged = p != files.getLast();
                }
            }
            segments.put(s.base, s);
            later.add(s);
            next = s.nextOffset;
        }
        if (segments.isEmpty()) segments.put(0L, Segment.open(Segment.path(dir, 0), config.indexInterval(), clock.millis()));

        // Producer states: the newest snapshot, then every batch behind it.
        int from = 0;
        for (int i = later.size() - 1; i >= 0 && !snapshotUsed; i--) if (producers.load(later.get(i).sibling(".producers"))) {
            from = i;
            snapshotUsed = true;
        }
        for (Segment s : later.subList(Math.min(from, later.size()), later.size())) s.forEach(this::remember);
        producers.forgetBefore(start());

        for (Segment s : later.subList(0, Math.max(0, later.size() - 1))) if (!s.sealed) s.seal();
        Segment last = active();
        end = last.nextOffset;
        if (last.sealed) startSegment(end);
        epochs.truncateTo(end);
        flushed = end;
        recovery = new Recovery(cut, scanned, trusted);
    }

    private void remember(Batch b) {
        producers.applied(b);
        try {
            epochs.assign(b.leaderEpoch(), b.baseOffset());
        } catch (IOException e) {
            throw new StorageException("writing the epochs of " + dir, e);
        }
    }

    public Recovery recovery() { return recovery; }

    // ---------- append ----------

    /**
     * Gives the batch its offsets and appends it. The checks come first, so a refused batch leaves no trace.
     *
     * @throws CorruptBatchException                          the bytes are not what the producer built
     * @throws OutOfOrderSequenceException                    a batch of this producer is missing before this one
     */
    public Appended appendAsLeader(ByteBuffer bytes, int leaderEpoch) {
        return appendAsLeader(verified(bytes), leaderEpoch);
    }

    /** The checksum is the most expensive part of an append. A caller that holds a lock around the append does this before it takes the lock. */
    public static Batch verified(ByteBuffer bytes) {
        Batch batch = Batch.at(bytes);
        if (batch == null || batch.size() != bytes.remaining() || batch.recordCount() != batch.lastOffsetDelta() + 1)
            throw new CorruptBatchException("expected exactly one batch without holes");
        batch.verify();
        return batch;
    }

    public Appended appendAsLeader(Batch batch, int leaderEpoch) {
        writer.lock();
        try {
            switch (producers.check(batch)) {
                case ProducerStates.Verdict.Duplicate(long base, long last) -> { return new Appended(base, last, true); }
                case ProducerStates.Verdict.OutOfOrder(int expected, int got) -> throw new OutOfOrderSequenceException(expected, got);
                case ProducerStates.Verdict.Accept() -> { }
            }
            batch.place(end, leaderEpoch);
            write(batch, batch.bytes());
            return new Appended(batch.baseOffset(), batch.lastOffset(), false);
        } finally {
            writer.unlock();
        }
    }

    /** Appends batches as the leader wrote them, offsets included. Holes are allowed (compaction), going back is not. */
    public void appendAsFollower(ByteBuffer bytes) {
        List<Batch> batches = Batch.all(bytes);
        batches.forEach(Batch::verify);
        writer.lock();
        try {
            for (Batch b : batches) {
                if (b.baseOffset() < end) throw new IllegalStateException("batch at " + b.baseOffset() + " but the log already ends at " + end);
                write(b, b.bytes());
            }
        } finally {
            writer.unlock();
        }
    }

    private void write(Batch batch, ByteBuffer bytes) {
        try {
            Segment s = active();
            boolean full = (long) s.size + batch.size() > config.segmentBytes() || batch.lastOffset() - s.base > Integer.MAX_VALUE;
            boolean old = clock.millis() - s.createdAt > config.segmentMs();
            if (s.size > 0 && (full || old)) s = roll();
            epochs.assign(batch.leaderEpoch(), batch.baseOffset());
            s.append(bytes);
            producers.applied(batch);
            end = s.nextOffset;                             // last: now readers may look for it
        } catch (IOException e) {
            throw new StorageException("appending to " + dir, e);
        }
    }

    private Segment roll() throws IOException {
        Segment old = active();
        old.seal();
        flushed = Math.max(flushed, end);
        return startSegment(end);
    }

    private Segment startSegment(long base) throws IOException {
        Segment s = Segment.open(Segment.path(dir, base), config.indexInterval(), clock.millis());
        producers.save(s.sibling(".producers"));            // so a restart needs only this segment to rebuild the states
        segments.put(base, s);
        return s;
    }

    private Segment active() { return segments.lastEntry().getValue(); }

    // ---------- read ----------

    /**
     * Whole batches from the one that holds the offset, at most maxBytes, but never less than one batch, so a large batch cannot block a reader.
     *
     * @param upTo exclusive: a consumer passes the high watermark, a follower passes the end
     */
    public LogSlice read(long offset, int maxBytes, long upTo) {
        long last = end;
        if (offset < start() || offset > last) throw new OffsetOutOfRangeException(offset, start(), last);
        long limit = Math.min(upTo, last);
        if (offset >= limit) return LogSlice.EMPTY;
        try {
            for (var e = segments.floorEntry(offset); e != null; e = segments.higherEntry(e.getKey())) {
                Segment s = e.getValue();
                if (s.base >= limit) return LogSlice.EMPTY;
                int size = s.size;                          // before the search: a batch found is then inside
                if (!s.acquire()) continue;                 // retention was faster
                boolean handedOver = false;
                try {
                    Segment.Found first = s.find(offset);
                    if (first == null || first.position() >= size) continue;      // a hole at the end of this segment
                    int until = size;
                    if (limit < s.nextOffset) {
                        Segment.Found behind = s.find(limit);
                        until = behind == null ? size : behind.position();
                    }
                    if (until <= first.position()) return LogSlice.EMPTY;
                    int length = Math.min(until - first.position(), Math.max(maxBytes, first.bytes()));
                    handedOver = true;
                    return new LogSlice(s, first.position(), length);
                } finally {
                    if (!handedOver) s.release();
                }
            }
            return LogSlice.EMPTY;
        } catch (IOException e) {
            throw new StorageException("reading " + dir, e);
        }
    }

    /** The offset of the first message at or after the time; the end when there is none. */
    public long offsetForTime(long timestamp) {
        try {
            for (Segment s : segments.values()) {
                if (s.maxTimestamp < timestamp) continue;
                Segment.Found f = s.findTime(timestamp);
                if (f == null) continue;
                for (Message m : s.readBatch(f).messages()) if (m.timestamp() >= timestamp) return m.offset();
            }
            return end;
        } catch (IOException e) {
            throw new StorageException("reading " + dir, e);
        }
    }

    /** Every batch, oldest first: used to load offsets and metadata. */
    public void forEach(Consumer<Batch> each) {
        try {
            for (Segment s : segments.values()) s.forEach(each);
        } catch (IOException e) {
            throw new StorageException("reading " + dir, e);
        }
    }

    public long start() { return segments.firstKey(); }
    public long end() { return end; }
    public long flushed() { return flushed; }
    public int segmentCount() { return segments.size(); }
    public LogConfig config() { return config; }
    public long sizeInBytes() { return segments.values().stream().mapToLong(s -> s.size).sum(); }

    public record SegmentInfo(long baseOffset, long nextOffset, int bytes, int indexEntries, boolean sealed) {}

    public List<SegmentInfo> describe() {
        return segments.values().stream().map(s -> new SegmentInfo(s.base, s.nextOffset, s.size, s.index.entries(), s.sealed)).toList();
    }

    int knownProducers() { return producers.size(); }

    // ---------- flush ----------

    /**
     * Makes everything up to the offset survive a power cut. Threads that arrive while one flush runs wait for it and then share the next one:
     * twenty waiting producers cost two flushes, not twenty.
     */
    public void flushTo(long offset) {
        if (flushed >= offset) return;
        flusher.lock();
        try {
            if (flushed >= offset) return;
            long target = end;
            Segment s = active();
            if (s.acquire()) {                              // otherwise it was closed, and thereby forced, a moment ago
                try {
                    s.channel.force(false);                 // earlier segments were forced when they were closed
                } finally {
                    s.release();
                }
            }
            flushed = Math.max(flushed, target);
        } catch (IOException e) {
            throw new StorageException("flushing " + dir, e);
        } finally {
            flusher.unlock();
        }
    }

    // ---------- replication helpers ----------

    public int latestEpoch() {
        writer.lock();
        try {
            return epochs.latest();
        } finally {
            writer.unlock();
        }
    }

    public EpochEnd endOfEpoch(int epoch) {
        writer.lock();
        try {
            return epochs.endOf(epoch, end);
        } finally {
            writer.unlock();
        }
    }

    /** A new leader marks where its epoch begins, before it writes anything. */
    public void beginEpoch(int epoch) {
        writer.lock();
        try {
            epochs.assign(epoch, end);
        } catch (IOException e) {
            throw new StorageException("writing the epochs of " + dir, e);
        } finally {
            writer.unlock();
        }
    }

    /** Removes everything from this offset on. A follower does this when its last messages are not in the log of the new leader. */
    public void truncateTo(long offset) {
        writer.lock();
        flusher.lock();
        try {
            if (offset < end) {
                if (offset <= start()) {
                    resetTo(offset);
                    return;
                }
                while (active().base >= offset) segments.pollLastEntry().getValue().delete();
                Segment s = active();
                producers.clear();
                s.truncateTo(offset, b -> { });
                s.sealed = false;
                end = s.nextOffset;
                flushed = Math.min(flushed, end);
                rebuildProducers();
            }
            epochs.truncateTo(offset);
        } catch (IOException e) {
            throw new StorageException("truncating " + dir, e);
        } finally {
            flusher.unlock();
            writer.unlock();
        }
    }

    private void rebuildProducers() throws IOException {
        var all = new ArrayList<>(segments.values());
        int from = 0;
        for (int i = all.size() - 1; i >= 0; i--) if (producers.load(all.get(i).sibling(".producers"))) {
            from = i;
            break;
        }
        for (Segment s : all.subList(from, all.size())) s.forEach(producers::applied);
    }

    /** Throws everything away and starts at this offset: for a follower that was away longer than the leader keeps data. */
    public void resetTo(long offset) {
        writer.lock();
        flusher.lock();
        try {
            producers.clear();
            epochs.clear();
            var old = List.copyOf(segments.values());
            for (Segment s : old) {                         // delete first: the new segment may have the same name
                s.delete();
            }
            segments.put(offset, Segment.open(Segment.path(dir, offset), config.indexInterval(), clock.millis()));
            for (Segment s : old) if (s.base != offset) segments.remove(s.base);
            end = offset;
            flushed = offset;
        } catch (IOException e) {
            throw new StorageException("resetting " + dir, e);
        } finally {
            flusher.unlock();
            writer.unlock();
        }
    }

    // ---------- retention ----------

    /**
     * Deletes whole closed segments by age and by size. Nothing at or above the limit goes: the leader passes the high watermark, because a
     * message that is not yet on every in-sync replica must not disappear here.
     *
     * @return the number of deleted segments
     */
    public int applyRetention(long limit) {
        writer.lock();
        try {
            Segment a = active();
            if (a.size > 0 && clock.millis() - a.createdAt > config.segmentMs()) roll();
            if (config.compact()) return 0;
            int deleted = 0;
            long total = sizeInBytes(), now = clock.millis();
            while (segments.size() > 1) {
                Segment s = segments.firstEntry().getValue();
                boolean tooOld = config.retentionMs() >= 0 && s.maxTimestamp < now - config.retentionMs();
                boolean tooMuch = config.retentionBytes() >= 0 && total > config.retentionBytes();
                if (s.nextOffset > limit || !(tooOld || tooMuch)) break;
                total -= s.size;
                dropFirst();
                deleted++;
            }
            producers.forgetBefore(start());
            return deleted;
        } catch (IOException e) {
            throw new StorageException("deleting old segments of " + dir, e);
        } finally {
            writer.unlock();
        }
    }

    /** A follower deletes what its leader has deleted. */
    public void deleteBefore(long leaderStart) {
        writer.lock();
        try {
            while (segments.size() > 1 && segments.firstEntry().getValue().nextOffset <= leaderStart) dropFirst();
        } catch (IOException e) {
            throw new StorageException("deleting old segments of " + dir, e);
        } finally {
            writer.unlock();
        }
    }

    private void dropFirst() throws IOException {
        segments.pollFirstEntry().getValue().delete();      // out of the map first, so that no new reader finds it
    }

    // ---------- compaction ----------

    /**
     * Rewrites the closed segments so that only the newest message of every key is left, and merges small ones. Offsets do not change; the log
     * gets holes. Messages at or above the limit are neither removed nor used to remove older ones, because they could still be cut off.
     *
     * @return bytes saved
     */
    public long compact(long limit) {
        writer.lock();
        try {
            var closed = segments.values().stream().filter(s -> s.sealed && s.nextOffset <= limit).toList();
            if (closed.isEmpty() || closed.getLast().nextOffset == compactedUpTo) return 0;      // nothing new since the last time
            compactedUpTo = closed.getLast().nextOffset;
            Map<ByteBuffer, Long> newest = new HashMap<>();
            for (Segment s : segments.values()) s.forEach(b -> {
                if (b.nextOffset() <= limit) for (Message m : b.messages()) if (m.key() != null) newest.put(ByteBuffer.wrap(m.key()), m.offset());
            });
            long before = closed.stream().mapToLong(s -> s.size).sum(), after = 0;
            for (int i = 0; i < closed.size(); ) {
                int j = i;
                for (long sum = 0; j < closed.size() && (j == i || sum + closed.get(j).size <= config.segmentBytes()); j++) sum += closed.get(j).size;
                after += rewrite(closed.subList(i, j), newest).size;
                i = j;
            }
            return before - after;
        } catch (IOException e) {
            throw new StorageException("compacting " + dir, e);
        } finally {
            writer.unlock();
        }
    }

    private Segment rewrite(List<Segment> group, Map<ByteBuffer, Long> newest) throws IOException {
        Segment first = group.getFirst();
        long next = group.getLast().nextOffset;
        Path cleaned = first.sibling(".cleaned");
        try (var out = FileChannel.open(cleaned, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            for (Segment s : group) s.forEach(b -> {
                var kept = b.messages().stream().filter(m -> m.key() == null || newest.getOrDefault(ByteBuffer.wrap(m.key()), -1L) == m.offset()).toList();
                // The last batch stays even when it is empty: a new follower must be able to reach the end of the log.
                if (kept.isEmpty() && b.nextOffset() < next) return;
                ByteBuffer bytes = kept.size() == b.recordCount() ? b.bytes() : b.keeping(kept).bytes();
                try {
                    while (bytes.hasRemaining()) out.write(bytes);
                } catch (IOException e) {
                    throw new StorageException("compacting " + dir, e);
                }
            });
            out.force(true);
        }
        // Order for a crash at any point: without an index the segment is scanned, and segments that were merged are recognised by their offsets.
        Files.deleteIfExists(first.sibling(".index"));
        Files.move(cleaned, first.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        Segment merged = Segment.open(first.file, config.indexInterval(), first.createdAt);
        merged.recover(b -> { });
        merged.seal();
        segments.put(first.base, merged);
        first.release();                                    // the old file lives on for readers that still use it
        for (Segment s : group.subList(1, group.size())) {
            segments.remove(s.base);
            s.delete();
        }
        return merged;
    }

    // ---------- end ----------

    @Override
    public void close() {
        flushTo(end);
        abandon();
    }

    /** Closes the files without a flush, as a killed process would. */
    public void abandon() {
        segments.values().forEach(Segment::release);
    }
}
