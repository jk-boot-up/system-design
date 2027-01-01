package com.jkbootup.objects.node;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * One append-only file. Bytes that were written are never changed; space comes back only when a compaction writes a smaller file and renames it
 * over this one. The object stands for one opened file, so a reader that found its shard here before a compaction still reads the right bytes.
 */
final class Volume implements AutoCloseable {
    static final int HEADER = 32;
    private static final int MAGIC = 0x4F424A56;   // "OBJV"

    final int id;
    final Path path;
    /** Every record that was dead when the node had handed out this sequence number is gone from this file. See {@link VolumeStore#compact}. */
    final long cleanAsOf;
    final FileChannel channel;

    volatile long size;          // bytes appended, header included
    volatile long synced;        // bytes known to be on the disk
    long deadBytes;              // records that nobody can read any more; guarded by the store's write lock
    long tombstoneBytes;         // guarded by the store's write lock
    private final Object syncLock = new Object();

    private Volume(int id, Path path, long cleanAsOf, FileChannel channel, long size) {
        this.id = id;
        this.path = path;
        this.cleanAsOf = cleanAsOf;
        this.channel = channel;
        this.size = size;
    }

    static Volume create(int id, Path path, long cleanAsOf) throws IOException {
        FileChannel ch = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.READ, StandardOpenOption.WRITE);
        ByteBuffer b = ByteBuffer.allocate(HEADER);
        b.putInt(MAGIC).putInt(1).putInt(id).putInt(0).putLong(cleanAsOf);
        b.putInt(RecordHeader.crc(b.array(), 0, 24)).putInt(0).flip();
        writeFully(ch, 0, b);
        return new Volume(id, path, cleanAsOf, ch, HEADER);
    }

    static Volume open(int id, Path path) throws IOException {
        FileChannel ch = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE);
        ByteBuffer b = ByteBuffer.allocate(HEADER);
        // A damaged file header costs only the compaction bookmark: the records behind it have checksums of their own.
        boolean ok = readFully(ch, 0, b) && b.getInt(0) == MAGIC && b.getInt(24) == RecordHeader.crc(b.array(), 0, 24);
        return new Volume(id, path, ok ? b.getLong(16) : 0, ch, Math.max(HEADER, ch.size()));
    }

    /** Appends header and data; the caller holds the write lock. The record is not durable before {@link #syncUpTo}. */
    long append(RecordHeader h, byte[] data, int offset) throws IOException {
        long at = size;
        ByteBuffer head = ByteBuffer.allocate(RecordHeader.SIZE);
        h.writeTo(head);
        writeFully(channel, at, head.flip());
        if (h.length() > 0) writeFully(channel, at + RecordHeader.SIZE, ByteBuffer.wrap(data, offset, h.length()));
        int pad = (int) (h.sizeOnDisk() - RecordHeader.SIZE - h.length());
        if (pad > 0) writeFully(channel, at + RecordHeader.SIZE + h.length(), ByteBuffer.allocate(pad));
        size = at + h.sizeOnDisk();
        return at;
    }

    /**
     * Group commit. Writers queue on the lock while one of them forces the file; that one call covers everything appended before it began, so most of
     * those who waited find their bytes already safe and return without a disk write of their own.
     */
    boolean syncUpTo(long end) throws IOException {
        if (synced >= end) return false;
        synchronized (syncLock) {
            if (synced >= end) return false;
            long covered = size;
            channel.force(false);
            synced = covered;
            return true;
        }
    }

    RecordHeader readHeader(long at) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(RecordHeader.SIZE);
        return readFully(channel, at, b) ? RecordHeader.readFrom(b.flip()) : null;
    }

    byte[] readData(long recordAt, int length) throws IOException {
        byte[] data = new byte[length];
        if (!readFully(channel, recordAt + RecordHeader.SIZE, ByteBuffer.wrap(data))) throw new EOFException("record goes past the end of " + path);
        return data;
    }

    void truncate(long at) throws IOException {
        channel.truncate(at);
        channel.force(true);
        size = at;
    }

    private static void writeFully(FileChannel ch, long at, ByteBuffer b) throws IOException {
        while (b.hasRemaining()) at += ch.write(b, at);
    }

    private static boolean readFully(FileChannel ch, long at, ByteBuffer b) throws IOException {
        while (b.hasRemaining()) {
            int n = ch.read(b, at);
            if (n < 0) return false;
            at += n;
        }
        return true;
    }

    static void syncDirectory(Path dir) throws IOException {
        try (FileChannel d = FileChannel.open(dir, StandardOpenOption.READ)) { d.force(true); }
    }

    void delete() throws IOException {
        close();
        Files.deleteIfExists(path);
    }

    @Override
    public void close() throws IOException { channel.close(); }
}
