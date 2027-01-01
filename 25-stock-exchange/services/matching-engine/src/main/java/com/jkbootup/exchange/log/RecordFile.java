package com.jkbootup.exchange.log;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * An append-only file of records that all have the same size and are numbered 1, 2, 3… without a gap. So the place of record n is arithmetic,
 * and there is no index to build, to keep in memory or to repair. The file is cut into segments so that old days can be moved away.
 *
 * <p>One thread appends. Any thread may read what {@link #written()} says is there: reads name their position and do not disturb the writer. The threads that
 * use it must never be interrupted, because Java closes a file channel when that happens.
 */
public final class RecordFile implements AutoCloseable {
    /** Checks one record: is the checksum right, and does it carry this number? */
    @FunctionalInterface
    public interface Check {
        boolean valid(ByteBuffer b, int at, long number);
    }

    private final Path dir;
    private final String prefix;
    private final int recordBytes;
    private final long perSegment;
    private volatile FileChannel[] segments = {};
    private volatile long written;

    public RecordFile(Path dir, String prefix, int recordBytes, long perSegment) {
        this.dir = dir;
        this.prefix = prefix;
        this.recordBytes = recordBytes;
        this.perSegment = perSegment;
        try {
            Files.createDirectories(dir);
            List<Path> files = new ArrayList<>();
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(p -> p.getFileName().toString().startsWith(prefix + "-") && p.toString().endsWith(".log")).sorted().forEach(files::add);
            }
            List<FileChannel> open = new ArrayList<>();
            for (int i = 0; i < files.size(); i++) {
                if (!files.get(i).equals(path(i))) throw new CorruptLogException("segment " + path(i).getFileName() + " is missing");
                open.add(FileChannel.open(files.get(i), StandardOpenOption.READ, StandardOpenOption.WRITE));
                long records = open.get(i).size() / recordBytes;
                if (i < files.size() - 1 && records != perSegment) throw new CorruptLogException("segment " + files.get(i).getFileName() + " is short");
                written += records;
            }
            segments = open.toArray(FileChannel[]::new);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Path path(int segment) {
        return dir.resolve("%s-%016d.log".formatted(prefix, segment * perSegment + 1));
    }

    public static ByteBuffer buffer(int bytes) {
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** The number of the last record in the file. It is in the operating system's memory, not necessarily on the disk: see {@link #force()}. */
    public long written() {
        return written;
    }

    /**
     * Looks at the records after {@code trusted}. A crash in the middle of a write leaves a broken <i>end</i>: that part was never confirmed to anybody and is cut
     * off. A broken record with good ones behind it is something else, namely a damaged disk, and going on would silently change history: that throws.
     *
     * @return how many records were cut off
     */
    public long repairTail(long trusted, Check check) {
        ByteBuffer b = buffer(recordBytes * 1024);
        long firstBad = 0, end = written;
        for (long n = trusted + 1; n <= end; ) {
            int got = read(n, b, 1024);
            for (int i = 0; i < got; i++, n++) {
                boolean good = check.valid(b, i * recordBytes, n);
                if (!good && firstBad == 0) firstBad = n;
                if (good && firstBad != 0) {
                    throw new CorruptLogException(prefix + " record " + firstBad + " is damaged but record " + n + " after it is good");
                }
            }
        }
        long keep = firstBad == 0 ? end : firstBad - 1;
        truncateAfter(keep);                          // also cuts half a record, which the count above did not see
        return end - keep;
    }

    /** Appends whole records; the buffer lies between position and limit. */
    public void append(ByteBuffer b) {
        try {
            while (b.hasRemaining()) {
                long inSegment = written % perSegment;
                int index = (int) (written / perSegment);
                if (index == segments.length) roll(index);
                int room = (int) Math.min(b.remaining(), (perSegment - inSegment) * recordBytes);
                int limit = b.limit();
                b.limit(b.position() + room);
                long at = inSegment * recordBytes;
                while (b.hasRemaining()) at += segments[index].write(b, at);
                b.limit(limit);
                written += room / recordBytes;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void roll(int index) throws IOException {
        if (index > 0) segments[index - 1].force(true);                 // force() below touches only the newest segment
        FileChannel[] more = java.util.Arrays.copyOf(segments, index + 1);
        more[index] = FileChannel.open(path(index), StandardOpenOption.CREATE_NEW, StandardOpenOption.READ, StandardOpenOption.WRITE);
        segments = more;
        syncDirectory(dir);
    }

    /** Returns when everything appended before is on the disk. */
    public void force() {
        try {
            FileChannel[] s = segments;
            if (s.length > 0) s[s.length - 1].force(false);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Fills the buffer from offset 0 with up to {@code max} records from number {@code from}; returns how many. */
    public int read(long from, ByteBuffer b, int max) {
        long left = written - from + 1;
        if (left <= 0) return 0;
        int index = (int) ((from - 1) / perSegment);
        long inSegment = (from - 1) % perSegment;
        int n = (int) Math.min(Math.min(left, max), Math.min(b.capacity() / recordBytes, perSegment - inSegment));
        try {
            b.clear().limit(n * recordBytes);
            long at = inSegment * recordBytes;
            while (b.hasRemaining()) {
                int r = segments[index].read(b, at);
                if (r < 0) throw new CorruptLogException(prefix + " ends inside record " + from);
                at += r;
            }
            b.clear();
            return n;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Sends bytes from the file to a socket without copying them into this process. Positions are bytes from the very first record. */
    public long transfer(long bytePosition, long upToRecord, WritableByteChannel to) throws IOException {
        long left = upToRecord * recordBytes - bytePosition;
        if (left <= 0) return 0;
        long segmentBytes = perSegment * recordBytes;
        long at = bytePosition % segmentBytes;
        return segments[(int) (bytePosition / segmentBytes)].transferTo(at, Math.min(Math.min(left, segmentBytes - at), 1 << 20), to);
    }

    public void truncateAfter(long last) {
        try {
            int keep = (int) ((last + perSegment - 1) / perSegment);
            FileChannel[] s = segments;
            for (int i = s.length - 1; i >= keep; i--) {
                s[i].close();
                Files.delete(path(i));
            }
            if (keep > 0) {
                s[keep - 1].truncate((last - (keep - 1) * perSegment) * recordBytes);
                s[keep - 1].force(true);
            }
            segments = java.util.Arrays.copyOf(s, keep);
            written = last;
            syncDirectory(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A new file name is itself data of the directory, and survives a power cut only after this. */
    static void syncDirectory(Path dir) throws IOException {
        try (FileChannel d = FileChannel.open(dir, StandardOpenOption.READ)) {
            d.force(true);
        }
    }

    @Override
    public void close() {
        for (FileChannel c : segments) {
            try {
                c.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
