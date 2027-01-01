package com.jkbootup.queue.log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.zip.CRC32C;

/**
 * Finds the place in a segment where the search for an offset or a time should start. It has one entry for about every 4 KB of log, so it is
 * roughly a thousand times smaller than the data and one lookup ends with a scan of a few kilobytes.
 *
 * <p>While the segment is active the index lives only in memory: a restart scans the active segment anyway, to find a torn tail. When the
 * segment is closed the index is written once, with a footer, and from then on it is mapped into memory. A valid index file is therefore also
 * the mark that says "this segment was closed properly and need not be scanned".
 *
 * <p>Entry: offset relative to the segment (4), position (4), newest timestamp before that position (8). Footer: next offset (8), newest
 * timestamp of the segment (8), size of the log file (4), CRC-32C of everything before (4).
 */
final class SparseIndex {
    static final int ENTRY = 16, FOOTER = 24;

    private ByteBuffer entries = ByteBuffer.allocate(64 * ENTRY);
    private volatile int count;

    /** What the footer says about the segment. */
    record Sealed(SparseIndex index, long nextOffset, long maxTimestamp) {}

    /** Called by the single writer. Readers that see the old count miss only the newest entry and scan a little further. */
    void add(int relativeOffset, int position, long maxTimestampBefore) {
        if (entries.capacity() == count * ENTRY) entries = ByteBuffer.allocate(entries.capacity() * 2).put(0, entries, 0, count * ENTRY);
        int at = count * ENTRY;
        entries.putInt(at, relativeOffset).putInt(at + 4, position).putLong(at + 8, maxTimestampBefore);
        count++;
    }

    int entries() { return count; }

    /** The largest indexed position whose batch starts at or before the offset; 0 when there is none. */
    int floorPosition(long relativeOffset) {
        int n = count, low = 0, high = n - 1, found = -1;
        ByteBuffer e = entries;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (e.getInt(mid * ENTRY) <= relativeOffset) { found = mid; low = mid + 1; } else high = mid - 1;
        }
        return found < 0 ? 0 : e.getInt(found * ENTRY + 4);
    }

    /** The largest indexed position before which every message is older than the timestamp. */
    int positionBeforeTime(long timestamp) {
        int n = count, low = 0, high = n - 1, found = -1;
        ByteBuffer e = entries;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (e.getLong(mid * ENTRY + 8) < timestamp) { found = mid; low = mid + 1; } else high = mid - 1;
        }
        return found < 0 ? 0 : e.getInt(found * ENTRY + 4);
    }

    /** Written to a temporary file, forced, then renamed: the file is either complete or absent. */
    void seal(Path file, long nextOffset, long maxTimestamp, int logSize) throws IOException {
        ByteBuffer out = ByteBuffer.allocate(count * ENTRY + FOOTER);
        out.put(entries.slice(0, count * ENTRY)).putLong(nextOffset).putLong(maxTimestamp).putInt(logSize);
        out.putInt(crc(out.array(), out.position())).flip();
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (var ch = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            while (out.hasRemaining()) ch.write(out);
            ch.force(true);
        }
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        try (var ch = FileChannel.open(file, StandardOpenOption.READ)) {
            entries = ch.map(FileChannel.MapMode.READ_ONLY, 0, (long) count * ENTRY);
        }
    }

    /** Null when the file is missing, damaged, or does not describe a log file of this size: the caller then scans the segment. */
    static Sealed load(Path file, long logSize) throws IOException {
        if (!Files.exists(file)) return null;
        try (var ch = FileChannel.open(file, StandardOpenOption.READ)) {
            long size = ch.size();
            if (size < FOOTER || (size - FOOTER) % ENTRY != 0 || size > Integer.MAX_VALUE) return null;
            ByteBuffer map = ch.map(FileChannel.MapMode.READ_ONLY, 0, size);
            int end = (int) size;
            byte[] all = new byte[end - 4];
            map.get(0, all);
            if (map.getInt(end - 4) != crc(all, all.length) || map.getInt(end - 8) != logSize) return null;
            var index = new SparseIndex();
            index.entries = map;
            index.count = (end - FOOTER) / ENTRY;
            return new Sealed(index, map.getLong(end - FOOTER), map.getLong(end - FOOTER + 8));
        }
    }

    private static int crc(byte[] data, int length) {
        var crc = new CRC32C();
        crc.update(data, 0, length);
        return (int) crc.getValue();
    }
}
