package com.jkbootup.objects.node;

import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * Shards in a few big append-only files, and an index in memory that says where each one is.
 *
 * <p>Why not one file per shard: a file costs an inode, a directory entry and a journal write of the file system, and reading it cold costs a disk
 * access for each of those before the data. Here a write is one append and a read is one positioned read, whatever the number of shards.
 *
 * <p>What the class promises: a put that returned is on the disk; a read returns the exact bytes or an error, never wrong bytes; a shard that was
 * deleted does not come back, not after a restart and not after a compaction.
 */
final class VolumeStore implements AutoCloseable {

    /** Where a live shard is. Holding the {@link Volume} object, not its number, keeps the offset and the file it belongs to together. */
    record Location(Volume volume, long offset, int length, int crc) {
        long sizeOnDisk() { return RecordHeader.sizeOnDisk(length); }
    }

    record Stats(int shards, int volumes, long bytes, long deadBytes, long tombstoneBytes, long capacity, long syncs, long puts, int corrupt, long reclaimed, boolean failed) {}

    record Compaction(int volume, long before, long after) {}

    record ScrubResult(int checked, long bytes, int corrupt) {}

    static final class NotFound extends IOException { NotFound(ShardKey k) { super("no shard " + k); } }
    static final class Corrupt extends IOException { Corrupt(ShardKey k) { super("checksum mismatch in shard " + k); } }
    static final class BadUpload extends IOException { BadUpload(String m) { super(m); } }
    static final class Conflict extends IOException { Conflict(ShardKey k) { super("shard " + k + " exists with other content"); } }
    static final class Full extends IOException { Full() { super("the node has reached its capacity"); } }
    static final class ReadOnly extends IOException { ReadOnly(Throwable t) { super("writes are off since a disk error; restart the node after checking the disk", t); } }

    private final Path dir;
    private final long maxVolumeBytes;
    private final long capacity;
    private final ConcurrentSkipListMap<ShardKey, Location> index = new ConcurrentSkipListMap<>();
    private final TreeMap<Integer, Volume> volumes = new TreeMap<>();      // guarded by writeLock
    private final Set<ShardKey> corrupt = ConcurrentHashMap.newKeySet();
    private final Object writeLock = new Object();
    private final Object compactionLock = new Object();
    private final AtomicLong syncs = new AtomicLong(), puts = new AtomicLong(), reclaimed = new AtomicLong();
    private Volume active;                                                  // guarded by writeLock
    private long sequence;                                                  // guarded by writeLock
    private volatile Throwable failure;

    VolumeStore(Path dir, long maxVolumeBytes, long capacity) throws IOException {
        this.dir = dir;
        this.maxVolumeBytes = maxVolumeBytes;
        this.capacity = capacity;
        Files.createDirectories(dir);
        recover();
    }

    // ---------- write ----------

    /**
     * Stores a shard and returns once it is on the disk. Returns false when it was there already: a sender that lost the answer may simply send again.
     * With {@code replace} a new copy takes the place of the old one; only a repair asks for that.
     */
    boolean put(ShardKey key, byte[] data, int offset, int length, int crc, boolean replace) throws IOException {
        // The sender computed the checksum before the network; the same number is stored and checked at every read. One checksum guards the whole way.
        if (RecordHeader.crc(data, offset, length) != crc) throw new BadUpload("the bytes received do not match their checksum");
        Volume v;
        long end;
        boolean created = true;
        synchronized (writeLock) {
            if (failure != null) throw new ReadOnly(failure);
            Location old = index.get(key);
            if (old != null && !replace) {
                if (old.crc != crc || old.length != length) throw new Conflict(key);
                v = old.volume;
                end = old.offset + old.sizeOnDisk();
                created = false;               // but it may still be on its way to the disk: fall through to the sync
            } else {
                if (bytes() + RecordHeader.sizeOnDisk(length) > capacity) throw new Full();
                v = writable(RecordHeader.sizeOnDisk(length));
                long at = appendGuarded(v, new RecordHeader(RecordHeader.SHARD, key, length, ++sequence, crc), data, offset);
                index.put(key, new Location(v, at, length, crc));
                if (old != null) old.volume.deadBytes += old.sizeOnDisk();
                corrupt.remove(key);
                end = v.size;
            }
        }
        sync(v, end);
        puts.incrementAndGet();
        return created;
    }

    /** Removes the shards by appending a tombstone for each; the bytes stay until a compaction. Deleting what is not there is no error. */
    int delete(List<ShardKey> keys) throws IOException {
        Volume last = null;
        long end = 0;
        int removed = 0;
        synchronized (writeLock) {
            if (failure != null) throw new ReadOnly(failure);
            for (ShardKey key : keys) {
                Location old = index.get(key);
                if (old == null) continue;
                Volume v = writable(RecordHeader.SIZE);
                appendGuarded(v, new RecordHeader(RecordHeader.TOMBSTONE, key, 0, ++sequence, 0), null, 0);
                v.tombstoneBytes += RecordHeader.SIZE;
                index.remove(key);
                old.volume.deadBytes += old.sizeOnDisk();
                corrupt.remove(key);
                last = v;                      // an earlier volume was synced when it was closed for writing
                end = v.size;
                removed++;
            }
        }
        if (last != null) sync(last, end);
        return removed;
    }

    int deleteBlob(UUID blob) throws IOException {
        return delete(List.copyOf(index.subMap(ShardKey.lowest(blob), true, ShardKey.highest(blob), true).keySet()));
    }

    private long appendGuarded(Volume v, RecordHeader h, byte[] data, int offset) throws IOException {
        try {
            return v.append(h, data, offset);
        } catch (IOException e) {
            failure = e;
            throw e;
        }
    }

    private void sync(Volume v, long end) throws IOException {
        try {
            if (v.syncUpTo(end)) syncs.incrementAndGet();
        } catch (ClosedChannelException e) {
            // Only a compaction closes a volume while the store is open, and it reads sealed volumes, which are synced already.
            if (v.synced < end) throw e;
        } catch (IOException e) {
            // After a failed fsync the kernel may have dropped the dirty pages, and a second fsync can report success for data that is lost.
            // So the node stops taking writes instead of trying again.
            failure = e;
            throw e;
        }
    }

    private Volume writable(long recordSize) throws IOException {
        if (active != null && active.size > Volume.HEADER && active.size + recordSize > maxVolumeBytes) {
            sync(active, active.size);
            active = null;
        }
        if (active == null) {
            int id = volumes.isEmpty() ? 1 : volumes.lastKey() + 1;
            active = Volume.create(id, file(id), 0);
            Volume.syncDirectory(dir);
            volumes.put(id, active);
        }
        return active;
    }

    // ---------- read ----------

    byte[] read(ShardKey key) throws IOException {
        while (true) {
            Location at = index.get(key);
            if (at == null) throw new NotFound(key);
            try {
                byte[] data = at.volume.readData(at.offset, at.length);
                if (RecordHeader.crc(data, 0, data.length) != at.crc) {
                    if (index.get(key) == at) corrupt.add(key);
                    throw new Corrupt(key);
                }
                return data;
            } catch (ClosedChannelException e) {
                if (index.get(key) == at) throw e;     // the store is closing; otherwise a compaction moved the shard: look again
            } catch (java.io.EOFException e) {
                corrupt.add(key);
                throw new Corrupt(key);
            }
        }
    }

    Location locate(ShardKey key) { return index.get(key); }

    boolean isCorrupt(ShardKey key) { return corrupt.contains(key); }

    List<ShardKey> corruptShards() { return corrupt.stream().sorted().toList(); }

    /** Keys after {@code after} in order: the auditor walks through a node page by page. */
    List<ShardKey> keys(ShardKey after, int limit) {
        var tail = after == null ? index : index.tailMap(after, false);
        return tail.keySet().stream().limit(limit).toList();
    }

    Stats stats() {
        synchronized (writeLock) {
            long dead = 0, tombs = 0;
            for (Volume v : volumes.values()) { dead += v.deadBytes; tombs += v.tombstoneBytes; }
            return new Stats(index.size(), volumes.size(), bytes(), dead, tombs, capacity, syncs.get(), puts.get(), corrupt.size(), reclaimed.get(), failure != null);
        }
    }

    private long bytes() {
        long sum = 0;
        for (Volume v : volumes.values()) sum += v.size;
        return sum;
    }

    // ---------- scrub ----------

    /**
     * Reads every shard and compares its checksum. Disks lose bits silently, and a shard that nobody asks for would rot unnoticed until the day it is
     * needed for a repair. {@code bytesPerSecond} keeps the scrub out of the way of real requests.
     */
    ScrubResult scrub(long bytesPerSecond) throws InterruptedException {
        int checked = 0, bad = 0;
        long bytes = 0, began = System.nanoTime();
        for (ShardKey key : index.keySet()) {
            try {
                bytes += read(key).length;
            } catch (NotFound e) {
                continue;
            } catch (IOException e) {
                bad++;
            }
            checked++;
            long due = (long) (bytes * 1e9 / bytesPerSecond) - (System.nanoTime() - began);
            if (due > 1_000_000) Thread.sleep(due / 1_000_000);
        }
        return new ScrubResult(checked, bytes, bad);
    }

    // ---------- compaction ----------

    /** Compacts every sealed volume of which at least {@code ratio} is garbage. */
    List<Compaction> compact(double ratio) throws IOException {
        List<Compaction> done = new ArrayList<>();
        List<Integer> ids;
        synchronized (writeLock) { ids = List.copyOf(volumes.keySet()); }
        for (int id : ids) {                    // from old to new: cleaning old volumes first lets newer ones drop their tombstones in the same round
            Volume v;
            synchronized (writeLock) {
                v = volumes.get(id);
                if (v == null || v == active || failure != null) continue;
                long garbage = v.deadBytes + (tombstonesNeeded(v) ? 0 : v.tombstoneBytes);
                if (garbage == 0 || garbage < ratio * (v.size - Volume.HEADER)) continue;
            }
            done.add(compactVolume(v));
        }
        return done;
    }

    private boolean tombstonesNeeded(Volume v) {
        for (Volume lower : volumes.headMap(v.id).values()) if (lower.deadBytes > 0) return true;
        return false;
    }

    /**
     * Writes the live records of one sealed volume to a new file and renames it over the old one, under the same number. Keeping the number keeps
     * the order of the log: a record in a lower volume is older than one in a higher volume, before and after.
     *
     * <p>A tombstone may go only when no older volume can still hold a record that it kills; otherwise the next restart would find that record
     * without its tombstone and the deleted shard would be back. An older volume is safe when it has no dead record at all, or when it was itself
     * compacted after the delete ({@code cleanAsOf}).
     */
    private Compaction compactVolume(Volume old) throws IOException {
        synchronized (compactionLock) {
            Path temp = dir.resolve(name(old.id) + ".compact");
            long asOf;
            List<Long> olderCleanAsOf = new ArrayList<>();
            synchronized (writeLock) {
                asOf = sequence;
                for (Volume v : volumes.headMap(old.id).values()) if (v.deadBytes > 0) olderCleanAsOf.add(v.cleanAsOf);
            }
            long safeBefore = olderCleanAsOf.stream().mapToLong(Long::longValue).min().orElse(Long.MAX_VALUE);
            Volume fresh = Volume.create(old.id, temp, asOf);
            Map<ShardKey, long[]> moved = new HashMap<>();
            long tombs = 0;
            boolean empty = true;
            for (long at = Volume.HEADER; at < old.size; ) {
                RecordHeader h = old.readHeader(at);
                if (h == null) { at += 8; continue; }              // a damaged header: look for the next intact one
                if (h.type() == RecordHeader.TOMBSTONE) {
                    if (h.sequence() > safeBefore) { fresh.append(h, null, 0); tombs += RecordHeader.SIZE; empty = false; }
                } else {
                    Location live = index.get(h.key());
                    if (live != null && live.volume == old && live.offset == at) {
                        // Copied as it is, damaged or not: the stored checksum travels along, so damage stays visible and is not made "valid".
                        moved.put(h.key(), new long[] {at, fresh.append(h, old.readData(at, h.length()), 0)});
                        empty = false;
                    }
                }
                at += h.sizeOnDisk();
            }
            fresh.syncUpTo(fresh.size);
            long before = old.size, after;
            synchronized (writeLock) {
                if (empty) {
                    fresh.delete();
                    volumes.remove(old.id);
                    after = 0;
                    old.delete();
                } else {
                    Files.move(temp, old.path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    Volume now = Volume.open(old.id, old.path);    // same file, opened under its final name
                    fresh.close();
                    now.synced = now.size;
                    now.tombstoneBytes = tombs;
                    for (var e : moved.entrySet()) {
                        Location was = index.get(e.getKey());
                        if (was != null && was.volume == old && was.offset == e.getValue()[0]) {
                            index.put(e.getKey(), new Location(now, e.getValue()[1], was.length, was.crc));
                        } else {                                   // deleted or replaced while we copied
                            now.deadBytes += RecordHeader.sizeOnDisk(now.readHeader(e.getValue()[1]).length());
                        }
                    }
                    volumes.put(old.id, now);
                    after = now.size;
                    old.close();
                }
                Volume.syncDirectory(dir);
            }
            reclaimed.addAndGet(before - after);
            return new Compaction(old.id, before, after);
        }
    }

    // ---------- recovery ----------

    /** Rebuilds the index by reading the record headers of all volumes in order. The files are the only truth; there is no second file to disagree. */
    private void recover() throws IOException {
        TreeMap<Integer, Path> found = new TreeMap<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.toList()) {
                String n = p.getFileName().toString();
                if (n.endsWith(".compact")) Files.delete(p);       // a compaction that did not finish: the old file is still complete
                else if (n.matches("volume-\\d{6}\\.dat")) found.put(Integer.parseInt(n.substring(7, 13)), p);
            }
        }
        for (var e : found.entrySet()) {
            Volume v = Volume.open(e.getKey(), e.getValue());
            volumes.put(v.id, v);
            sequence = Math.max(sequence, v.cleanAsOf);
            replay(v, e.getKey().equals(found.lastKey()));
            v.syncUpTo(v.size);
        }
        if (!volumes.isEmpty() && volumes.lastEntry().getValue().size < maxVolumeBytes) active = volumes.lastEntry().getValue();
    }

    private void replay(Volume v, boolean last) throws IOException {
        long at = Volume.HEADER, goodEnd = Volume.HEADER, fileEnd = v.size;
        while (at + RecordHeader.SIZE <= fileEnd) {
            RecordHeader h = v.readHeader(at);
            if (h == null || at + h.sizeOnDisk() > fileEnd) { at += 8; continue; }
            boolean torn = false;
            if (h.type() == RecordHeader.SHARD) {
                // In the file that was being written, the header may have reached the disk without its data. Such a put was never confirmed.
                if (last && at + h.sizeOnDisk() == fileEnd) torn = RecordHeader.crc(v.readData(at, h.length()), 0, h.length()) != h.dataCrc();
                if (!torn) {
                    Location old = index.put(h.key(), new Location(v, at, h.length(), h.dataCrc()));
                    if (old != null) old.volume.deadBytes += old.sizeOnDisk();
                }
            } else {
                Location old = index.remove(h.key());
                if (old != null) old.volume.deadBytes += old.sizeOnDisk();
                v.tombstoneBytes += RecordHeader.SIZE;
            }
            if (torn) break;
            sequence = Math.max(sequence, h.sequence());
            at += h.sizeOnDisk();
            goodEnd = at;
        }
        if (last && goodEnd < fileEnd) v.truncate(goodEnd);        // the torn tail of the last write before the crash
    }

    private Path file(int id) { return dir.resolve(name(id)); }

    static String name(int id) { return "volume-%06d.dat".formatted(id); }

    @Override
    public void close() throws IOException {
        synchronized (compactionLock) {
            synchronized (writeLock) {
                for (Volume v : volumes.values()) {
                    if (failure == null) v.syncUpTo(v.size);
                    v.close();
                }
                if (failure == null) failure = new IOException("the store is closed");
            }
        }
    }
}
