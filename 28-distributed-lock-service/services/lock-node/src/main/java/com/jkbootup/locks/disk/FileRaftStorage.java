package com.jkbootup.locks.disk;

import com.jkbootup.locks.raft.Entry;
import com.jkbootup.locks.raft.LogWindow;
import com.jkbootup.locks.raft.RaftNode;
import com.jkbootup.locks.raft.RaftStorage;
import com.jkbootup.locks.raft.Snapshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.zip.CRC32C;

/**
 * Three small files in one directory: {@code vote}, {@code snapshot} and {@code log}.
 *
 * <p>The log is only ever added to. When a follower must replace entries, the new ones are written behind the old ones, and reading the file from the
 * start gives the right answer: an entry replaces everything from its index on. {@code vote}, {@code snapshot} and a shortened {@code log} are
 * written beside the old file and then renamed, so there is always one complete version.
 *
 * <p>Every record carries a checksum. A record that is cut off at the end of the file is a write that was never acknowledged and is dropped. A bad
 * record with good ones behind it is damage to data that may have been acknowledged, and the node refuses to start.
 */
public final class FileRaftStorage implements RaftStorage, AutoCloseable {
    private static final int LOG_MAGIC = 0x4C4F434B;
    private static final int LOG_HEADER = 4 + 8 + 8 + 4;
    private static final int RECORD_HEADER = 4 + 4;             // length, checksum
    private static final int MAX_RECORD = 64 << 20;

    private final Path dir;
    private final LongConsumer syncNanos;
    private final FileChannel guard;
    private long term;
    private int votedFor = RaftNode.NOBODY;
    private Snapshot snapshot = Snapshot.EMPTY;
    private LogWindow window = new LogWindow();
    private FileChannel log;
    private ByteBuffer buffer = ByteBuffer.allocateDirect(1 << 20);
    private boolean unsynced;
    private long syncedIndex;

    public FileRaftStorage(Path dir, LongConsumer syncNanos) {
        this.dir = dir;
        this.syncNanos = syncNanos;
        try {
            Files.createDirectories(dir);
            guard = FileChannel.open(dir.resolve("in-use"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock held;
            try {
                held = guard.tryLock();
            } catch (OverlappingFileLockException e) {
                held = null;
            }
            // Two processes on one directory would be two nodes with one vote.
            if (held == null) throw new IllegalStateException(dir + " is used by another node");
            Files.deleteIfExists(dir.resolve("log.new"));
            Files.deleteIfExists(dir.resolve("snapshot.new"));
            Files.deleteIfExists(dir.resolve("vote.new"));
            readVote();
            readSnapshot();
            openLog();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---------------------------------------------------------------- vote

    private void readVote() throws IOException {
        Path file = dir.resolve("vote");
        if (!Files.exists(file)) return;
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(file));
        if (b.remaining() != 16) throw new CorruptLogException("the vote file has " + b.remaining() + " bytes instead of 16");
        term = b.getLong();
        votedFor = b.getInt();
        if (b.getInt() != checksum(b.array(), 0, 12)) throw new CorruptLogException("the vote file fails its checksum");
    }

    @Override
    public void saveVote(long newTerm, int newVote) {
        if (newTerm < term) throw new IllegalArgumentException("terms never go back: " + term + " to " + newTerm);
        ByteBuffer b = ByteBuffer.allocate(16).putLong(newTerm).putInt(newVote);
        b.putInt(checksum(b.array(), 0, 12)).flip();
        replace("vote", b);
        term = newTerm;
        votedFor = newVote;
    }

    // ---------------------------------------------------------------- snapshot

    private void readSnapshot() throws IOException {
        Path file = dir.resolve("snapshot");
        if (!Files.exists(file)) return;
        byte[] all = Files.readAllBytes(file);
        ByteBuffer b = ByteBuffer.wrap(all);
        if (all.length < 20 || b.getInt(all.length - 4) != checksum(all, 0, all.length - 4)) {
            throw new CorruptLogException("the snapshot fails its checksum");
        }
        long index = b.getLong();
        long lastTerm = b.getLong();
        byte[] state = new byte[all.length - 20];
        b.get(state);
        snapshot = new Snapshot(index, lastTerm, state);
    }

    private void writeSnapshot(Snapshot s) {
        ByteBuffer b = ByteBuffer.allocate(s.state().length + 20).putLong(s.lastIndex()).putLong(s.lastTerm()).put(s.state());
        b.putInt(checksum(b.array(), 0, b.position())).flip();
        replace("snapshot", b);
        snapshot = s;
    }

    @Override
    public void saveSnapshot(Snapshot s, long dropUpTo) {
        sync();
        writeSnapshot(s);                       // the snapshot first: a crash before the next line leaves a log that is longer than needed
        window.dropUpTo(Math.min(dropUpTo, s.lastIndex()));
        rewriteLog();
    }

    @Override
    public void installSnapshot(Snapshot s) {
        writeSnapshot(s);
        fitLogToSnapshot();
        rewriteLog();
    }

    private void fitLogToSnapshot() {
        long i = snapshot.lastIndex();
        if (!window.has(i) || window.termAt(i) != snapshot.lastTerm()) window.reset(i, snapshot.lastTerm());
    }

    // ---------------------------------------------------------------- log

    private void openLog() throws IOException {
        Path file = dir.resolve("log");
        if (!Files.exists(file)) {
            window.reset(snapshot.lastIndex(), snapshot.lastTerm());
            rewriteLog();
            return;
        }
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(file));
        if (b.remaining() < LOG_HEADER || b.getInt(0) != LOG_MAGIC || b.getInt(LOG_HEADER - 4) != checksum(b.array(), 0, LOG_HEADER - 4)) {
            throw new CorruptLogException("the log has no valid header");
        }
        window = new LogWindow(b.getLong(4), b.getLong(12));
        b.position(LOG_HEADER);
        int good = LOG_HEADER;
        while (b.hasRemaining()) {
            Entry e = readRecord(b);
            if (e == null) break;
            if (e.index() <= window.base() || e.index() > window.lastIndex() + 1) throw new CorruptLogException("entry " + e.index() + " is out of place");
            window.append(List.of(e));
            good = b.position();
        }
        if (window.lastIndex() < snapshot.lastIndex() || window.base() < snapshot.lastIndex() && window.termAt(snapshot.lastIndex()) != snapshot.lastTerm()) {
            fitLogToSnapshot();                 // the process died between taking a snapshot from the leader and shortening the log
            rewriteLog();
            return;
        }
        log = FileChannel.open(file, StandardOpenOption.WRITE);
        if (good < b.limit()) {
            log.truncate(good);
            log.force(true);
        }
        log.position(good);
        syncedIndex = window.lastIndex();
    }

    /** The next record, or null if the file ends in the middle of one. */
    private static Entry readRecord(ByteBuffer b) {
        int start = b.position();
        if (b.remaining() < RECORD_HEADER) return null;
        int length = b.getInt();
        int sum = b.getInt();
        boolean plausible = length >= 16 && length <= MAX_RECORD;
        if (plausible && length > b.remaining()) return null;
        if (!plausible || checksum(b.array(), b.position(), length) != sum) {
            int end = plausible ? b.position() + length : b.limit();
            if (plausible && end == b.limit() || onlyZeros(b.array(), start, b.limit())) return null;       // the last write, half done
            throw new CorruptLogException("the log is damaged at byte " + start + ", with more records behind it");
        }
        long index = b.getLong();
        long term = b.getLong();
        byte[] command = new byte[length - 16];
        b.get(command);
        return new Entry(index, term, command);
    }

    private static boolean onlyZeros(byte[] a, int from, int to) {
        for (int i = from; i < to; i++) if (a[i] != 0) return false;
        return true;
    }

    @Override
    public void append(List<Entry> entries) {
        window.append(entries);
        syncedIndex = Math.min(syncedIndex, entries.getFirst().index() - 1);
        for (Entry e : entries) put(e);
        unsynced = true;
    }

    private void put(Entry e) {
        int length = 16 + e.command().length;
        if (buffer.remaining() < RECORD_HEADER + length) {
            writeBuffer();
            if (buffer.capacity() < RECORD_HEADER + length) buffer = ByteBuffer.allocateDirect(RECORD_HEADER + length);
        }
        byte[] body = new byte[length];
        ByteBuffer.wrap(body).putLong(e.index()).putLong(e.term()).put(e.command());
        buffer.putInt(length).putInt(checksum(body, 0, length)).put(body);
    }

    private void writeBuffer() {
        buffer.flip();
        try {
            while (buffer.hasRemaining()) log.write(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        buffer.clear();
    }

    @Override
    public void sync() {
        if (!unsynced) return;
        long start = System.nanoTime();
        writeBuffer();
        try {
            log.force(false);
        } catch (IOException e) {
            // After a failed fsync the system may have thrown the pages away and report success next time. The only safe answer is to stop.
            throw new UncheckedIOException("the disk refused a write", e);
        }
        syncNanos.accept(System.nanoTime() - start);
        unsynced = false;
        syncedIndex = window.lastIndex();
    }

    private void rewriteLog() {
        try {
            Path fresh = dir.resolve("log.new");
            FileChannel out = FileChannel.open(fresh, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            ByteBuffer header = ByteBuffer.allocate(LOG_HEADER).putInt(LOG_MAGIC).putLong(window.base()).putLong(window.baseTerm());
            header.putInt(checksum(header.array(), 0, LOG_HEADER - 4)).flip();
            FileChannel old = log;
            log = out;
            buffer.clear();                     // whatever was in it is also in the window
            buffer.put(header);
            for (Entry e : window.from(window.base() + 1, Integer.MAX_VALUE)) put(e);
            writeBuffer();
            out.force(true);
            if (old != null) old.close();
            Files.move(fresh, dir.resolve("log"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            syncDirectory();
            unsynced = false;
            syncedIndex = window.lastIndex();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---------------------------------------------------------------- helpers

    private void replace(String name, ByteBuffer content) {
        try {
            Path fresh = dir.resolve(name + ".new");
            try (FileChannel out = FileChannel.open(fresh, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                while (content.hasRemaining()) out.write(content);
                out.force(true);
            }
            Files.move(fresh, dir.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            syncDirectory();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A rename is durable only when the directory is. */
    private void syncDirectory() throws IOException {
        try (FileChannel d = FileChannel.open(dir, StandardOpenOption.READ)) {
            d.force(true);
        }
    }

    private static int checksum(byte[] bytes, int from, int length) {
        CRC32C crc = new CRC32C();
        crc.update(bytes, from, length);
        return (int) crc.getValue();
    }

    @Override
    public long term() {
        return term;
    }

    @Override
    public int votedFor() {
        return votedFor;
    }

    @Override
    public LogWindow log() {
        return window;
    }

    @Override
    public long syncedIndex() {
        return syncedIndex;
    }

    @Override
    public Snapshot snapshot() {
        return snapshot;
    }

    @Override
    public void close() {
        try {
            sync();
            log.close();
            guard.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
