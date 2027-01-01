package com.jkbootup.metrics.wal;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.CRC32C;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

/**
 * Write-ahead log. The newest samples live only in memory; this file is why a crash does not lose them.
 *
 * <p>A record is {@code length (4 bytes) | CRC-32C of the payload (4 bytes) | payload}. {@link #append} hands it to the operating
 * system before the samples become visible, so a killed process loses nothing. {@link #sync} forces it to the disk; it is called on
 * a timer, so a power cut loses at most one interval. An fsync per scrape would cost milliseconds to protect a few points of a graph.
 *
 * <p>Files are {@code 00000007.wal}. A checkpoint {@code 00000007.checkpoint} holds everything that is still needed from log
 * files up to and including 7, which can then be deleted.
 *
 * <p>{@code append}, {@code roll} and {@code close} are called under the append lock of the head; {@code sync} from any thread.
 */
public final class Wal implements AutoCloseable {
    static final int HEADER = 8;
    private static final int MAX_RECORD = 64 << 20;

    private final Path dir;
    private final long segmentBytes;
    private int segment;
    private volatile FileChannel channel;
    private long position;
    private volatile boolean dirty;

    /** What replay found, for the log line at start-up and for the tests. */
    public record Replay(int records, long droppedBytes, String note) {
    }

    public Wal(Path dir, long segmentBytes) throws IOException {
        this.dir = Files.createDirectories(dir);
        this.segmentBytes = segmentBytes;
        List<Integer> logs = numbers(".wal"), points = numbers(".checkpoint");
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : s.filter(p -> p.toString().endsWith(".tmp")).toList()) Files.delete(p);   // a checkpoint that was never finished
        }
        segment = Math.max(logs.isEmpty() ? 0 : logs.getLast(), points.isEmpty() ? 0 : points.getLast());
    }

    private Path file(int n, String suffix) {
        return dir.resolve(String.format("%08d%s", n, suffix));
    }

    private List<Integer> numbers(String suffix) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(suffix) && n.length() == 8 + suffix.length())
                    .map(n -> Integer.parseInt(n.substring(0, 8))).sorted().toList();
        }
    }

    /**
     * Feeds every intact record to {@code sink}, oldest first, and opens a fresh file for new ones. At the first record that is cut
     * short or fails its checksum the log ends: what follows cannot be trusted, because a record may depend on an earlier one
     * (samples name their series by number). The bad tail is cut off, later files are set aside as {@code .damaged}, not deleted.
     */
    public Replay replay(Consumer<ByteIn> sink) throws IOException {
        List<Integer> points = numbers(".checkpoint");
        int base = points.isEmpty() ? 0 : points.getLast();
        int records = 0;
        long dropped = 0;
        String note = "clean";
        List<Path> files = new ArrayList<>();
        if (base > 0) files.add(file(base, ".checkpoint"));
        for (int n : numbers(".wal")) {
            if (n > base) files.add(file(n, ".wal"));
            else Files.delete(file(n, ".wal"));                      // the crash came between writing the checkpoint and this clean-up
        }
        for (int i = 0; i < files.size(); i++) {
            Path f = files.get(i);
            long size = Files.size(f), good = 0;
            try (FileChannel c = FileChannel.open(f, READ)) {
                ByteBuffer head = ByteBuffer.allocate(HEADER);
                while (good < size) {
                    if (!readFully(c, head.clear(), good)) break;
                    int len = head.getInt(0);
                    if (len <= 0 || len > MAX_RECORD || good + HEADER + len > size) break;
                    ByteBuffer body = ByteBuffer.allocate(len);
                    if (!readFully(c, body, good + HEADER) || crc(body.array(), len) != head.getInt(4)) break;
                    sink.accept(new ByteIn(body.flip()));
                    records++;
                    good += HEADER + len;
                }
            }
            if (good == size) continue;
            dropped += size - good;
            note = "cut " + f.getFileName() + " at byte " + good + " of " + size;
            try (FileChannel c = FileChannel.open(f, WRITE)) {
                c.truncate(good);
                c.force(true);
            }
            for (Path later : files.subList(i + 1, files.size())) {
                dropped += Files.size(later);
                Files.move(later, later.resolveSibling(later.getFileName() + ".damaged"), StandardCopyOption.REPLACE_EXISTING);
            }
            break;
        }
        open(segment + 1);
        return new Replay(records, dropped, note);
    }

    private static boolean readFully(FileChannel c, ByteBuffer into, long at) throws IOException {
        while (into.hasRemaining()) {
            int n = c.read(into, at + into.position());
            if (n < 0) return false;
        }
        return true;
    }

    private void open(int n) throws IOException {
        FileChannel old = channel;
        FileChannel next = FileChannel.open(file(n, ".wal"), CREATE, WRITE, TRUNCATE_EXISTING);
        if (old != null) {
            old.force(false);
            old.close();
        }
        segment = n;
        position = 0;
        channel = next;
        forceDirectory(dir);
    }

    public void append(ByteOut payload) throws IOException {
        if (position >= segmentBytes) open(segment + 1);
        ByteBuffer rec = frame(payload);
        long start = position;
        try {
            while (rec.hasRemaining()) position += channel.write(rec, position);
        } catch (IOException e) {
            position = start;                                        // disk full: take the half record back, or it would hide later ones
            channel.truncate(start);
            throw e;
        }
        dirty = true;
    }

    private static ByteBuffer frame(ByteOut payload) {
        ByteBuffer rec = ByteBuffer.allocate(HEADER + payload.size());
        rec.putInt(payload.size()).putInt(crc(payload.array(), payload.size())).put(payload.array(), 0, payload.size());
        return rec.flip();
    }

    private static int crc(byte[] b, int len) {
        CRC32C c = new CRC32C();
        c.update(b, 0, len);
        return (int) c.getValue();
    }

    /** Forces written records to the disk. Appends go on meanwhile. */
    public void sync() throws IOException {
        if (!dirty) return;
        dirty = false;
        try {
            channel.force(false);
        } catch (java.nio.channels.ClosedChannelException rolled) {
            // the file was rolled a moment ago, and rolling forces it
        } catch (IOException e) {
            dirty = true;
            throw e;
        }
    }

    /** Starts a new file and returns the number of the one just finished, which a checkpoint can then replace. */
    public int roll() throws IOException {
        int done = segment;
        open(segment + 1);
        return done;
    }

    /**
     * Writes a checkpoint for log files up to {@code upTo}, then deletes them. The file appears under its real name only when it is
     * complete and on the disk, so a crash at any point leaves either the old files or the new one.
     */
    public void checkpoint(int upTo, Iterable<ByteOut> records) throws IOException {
        Path tmp = file(upTo, ".checkpoint.tmp"), done = file(upTo, ".checkpoint");
        try (FileChannel c = FileChannel.open(tmp, CREATE, WRITE, TRUNCATE_EXISTING)) {
            for (ByteOut r : records) {
                ByteBuffer b = frame(r);
                while (b.hasRemaining()) c.write(b);
            }
            c.force(true);
        }
        Files.move(tmp, done, StandardCopyOption.ATOMIC_MOVE);
        forceDirectory(dir);
        for (int n : numbers(".wal")) if (n <= upTo) Files.delete(file(n, ".wal"));
        for (int n : numbers(".checkpoint")) if (n < upTo) Files.delete(file(n, ".checkpoint"));
    }

    /** A new or renamed file survives a power cut only when its directory was forced too. */
    public static void forceDirectory(Path dir) throws IOException {
        try (FileChannel c = FileChannel.open(dir, READ)) {
            c.force(true);
        }
    }

    public long bytes() throws IOException {
        long sum = 0;
        for (String s : new String[]{".wal", ".checkpoint"}) for (int n : numbers(s)) sum += Files.size(file(n, s));
        return sum;
    }

    @Override
    public void close() throws IOException {
        if (channel != null) {
            channel.force(true);
            channel.close();
        }
    }
}
