package com.jkbootup.queue.log;

import com.jkbootup.queue.record.Batch;
import com.jkbootup.queue.record.CorruptBatchException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * One file of the log, named after its lowest possible offset. Only the last segment of a partition is written; all others never change,
 * apart from compaction, which replaces the whole file.
 *
 * <p>Reads use positional reads and need no lock. A fetch may still be sending a file while retention deletes it, so the file is counted:
 * deleting removes the name at once and the last user closes the channel.
 */
final class Segment {
    private static final int SCAN_CHUNK = 8192;

    final Path file;
    final long base;
    final FileChannel channel;
    private final int indexInterval;
    private final AtomicInteger users = new AtomicInteger(1);
    volatile SparseIndex index = new SparseIndex();
    volatile int size;
    volatile long nextOffset;
    volatile long maxTimestamp = Long.MIN_VALUE;
    volatile long createdAt;
    volatile boolean sealed;
    private int sinceIndexed;

    private Segment(Path file, long base, int indexInterval, FileChannel channel) {
        this.file = file;
        this.base = base;
        this.nextOffset = base;
        this.indexInterval = indexInterval;
        this.channel = channel;
    }

    static Path path(Path dir, long base) {
        return dir.resolve("%020d.log".formatted(base));
    }

    Path sibling(String suffix) {
        String name = file.getFileName().toString();
        return file.resolveSibling(name.substring(0, name.length() - 4) + suffix);
    }

    static Segment open(Path file, int indexInterval, long now) throws IOException {
        String name = file.getFileName().toString();
        var ch = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
        var s = new Segment(file, Long.parseLong(name.substring(0, name.length() - 4)), indexInterval, ch);
        s.createdAt = now;
        return s;
    }

    /** Trusts the index of a properly closed segment. Returns false when there is none: then {@link #recover} must scan. */
    boolean loadSealed() throws IOException {
        var known = SparseIndex.load(sibling(".index"), channel.size());
        if (known == null) return false;
        index = known.index();
        nextOffset = known.nextOffset();
        maxTimestamp = known.maxTimestamp();
        size = (int) channel.size();
        sealed = true;
        return true;
    }

    /**
     * Reads every batch, checks its checksum, rebuilds the index and cuts the file at the first byte that is not part of a whole, correct batch.
     *
     * @return the number of bytes that were cut off
     */
    long recover(Consumer<Batch> each) throws IOException {
        long length = channel.size();
        index = new SparseIndex();
        sinceIndexed = 0;
        size = 0;
        nextOffset = base;
        maxTimestamp = Long.MIN_VALUE;
        sealed = false;
        ByteBuffer prefix = ByteBuffer.allocate(Batch.PREFIX);
        while (length - size >= Batch.HEADER) {
            Batch batch;
            try {
                readFully(prefix.clear(), size);
                int bytes = Batch.sizeAt(prefix, 0);
                if (bytes > length - size) break;           // the file ends inside this batch: a torn write
                ByteBuffer whole = ByteBuffer.allocate(bytes);
                readFully(whole, size);
                batch = Batch.at(whole.flip());
                batch.verify();
                if (batch.baseOffset() < nextOffset) break; // zeroed or old blocks after a power cut can look like anything
            } catch (CorruptBatchException e) {
                break;
            }
            account(batch.baseOffset(), batch.size(), batch.nextOffset(), batch.maxTimestamp());
            each.accept(batch);
        }
        long cut = length - size;
        if (cut > 0) {
            channel.truncate(size);
            channel.force(true);
        }
        return cut;
    }

    /** Appends whole batches. When the disk fails half-way, the partial bytes are removed again before the error is reported. */
    void append(ByteBuffer batches) throws IOException {
        int start = size, position = size;
        ByteBuffer out = batches.duplicate();
        try {
            while (out.hasRemaining()) position += channel.write(out, position);
        } catch (IOException e) {
            channel.truncate(start);
            throw e;
        }
        // The size moves last: a reader never sees bytes that are not there yet.
        int at = batches.position();
        while (at < batches.limit()) {
            int bytes = Batch.sizeAt(batches, at);
            account(batches.getLong(at), bytes, Batch.lastOffsetAt(batches, at) + 1, Batch.maxTimestampAt(batches, at));
            at += bytes;
        }
    }

    private void account(long baseOffset, int bytes, long next, long newest) {
        if (sinceIndexed >= indexInterval || size == 0) {
            index.add((int) (baseOffset - base), size, maxTimestamp);
            sinceIndexed = 0;
        }
        sinceIndexed += bytes;
        maxTimestamp = Math.max(maxTimestamp, newest);
        nextOffset = next;
        size += bytes;
    }

    /** Position and size of a batch in this segment. */
    record Found(int position, int bytes) {}

    /** The first batch that holds the offset or lies after it; null when the segment has none. */
    Found find(long offset) throws IOException {
        return scan(index.floorPosition(offset - base), (buf, at) -> Batch.lastOffsetAt(buf, at) >= offset);
    }

    /** The first batch with a message at or after the time. */
    Found findTime(long timestamp) throws IOException {
        return scan(index.positionBeforeTime(timestamp), (buf, at) -> Batch.maxTimestampAt(buf, at) >= timestamp);
    }

    private interface Match { boolean test(ByteBuffer buffer, int at); }

    private Found scan(int from, Match match) throws IOException {
        int end = size, position = from;
        ByteBuffer chunk = ByteBuffer.allocate(SCAN_CHUNK);
        while (end - position >= Batch.HEADER) {
            chunk.clear().limit(Math.min(SCAN_CHUNK, end - position));
            readFully(chunk, position);
            int at = 0;
            while (chunk.limit() - at >= Batch.HEADER) {
                int bytes = Batch.sizeAt(chunk, at);
                if (match.test(chunk, at)) return new Found(position + at, bytes);
                at += bytes;
                if (at > chunk.limit()) break;              // a batch larger than the chunk: jump over its body
            }
            position += at;
        }
        return null;
    }

    Batch readBatch(Found f) throws IOException {
        ByteBuffer whole = ByteBuffer.allocate(f.bytes());
        readFully(whole, f.position());
        return Batch.at(whole.flip());
    }

    void forEach(Consumer<Batch> each) throws IOException {
        int end = size;
        ByteBuffer prefix = ByteBuffer.allocate(Batch.PREFIX);
        for (int position = 0; position < end; ) {
            readFully(prefix.clear(), position);
            var found = new Found(position, Batch.sizeAt(prefix, 0));
            each.accept(readBatch(found));
            position += found.bytes();
        }
    }

    private void readFully(ByteBuffer into, long position) throws IOException {
        while (into.hasRemaining()) {
            int n = channel.read(into, position);
            if (n < 0) throw new IOException("unexpected end of " + file + " at " + position);
            position += n;
        }
    }

    /** Forces the data, then writes the index: the order matters, because the index says "the data is complete". */
    void seal() throws IOException {
        channel.force(true);
        index.seal(sibling(".index"), nextOffset, maxTimestamp, size);
        sealed = true;
    }

    /** Cuts everything from the batch that holds the offset. The segment becomes the active one again. */
    void truncateTo(long offset, Consumer<Batch> each) throws IOException {
        Files.deleteIfExists(sibling(".index"));
        Found f = find(offset);
        if (f != null) channel.truncate(f.position());
        recover(each);
    }

    boolean acquire() {
        for (int n = users.get(); n > 0; n = users.get()) if (users.compareAndSet(n, n + 1)) return true;
        return false;
    }

    void release() {
        if (users.decrementAndGet() == 0) {
            try {
                channel.close();
            } catch (IOException e) {
                throw new StorageException("closing " + file, e);
            }
        }
    }

    void delete() throws IOException {
        Files.deleteIfExists(sibling(".index"));
        Files.deleteIfExists(sibling(".producers"));
        Files.deleteIfExists(file);
        release();
    }
}
