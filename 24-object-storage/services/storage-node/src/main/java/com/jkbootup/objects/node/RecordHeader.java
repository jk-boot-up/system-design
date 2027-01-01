package com.jkbootup.objects.node;

import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.zip.CRC32C;

/**
 * The 48 bytes in front of every record of a volume file. The header has a checksum of its own, because its length field decides where the next
 * record starts: a flipped bit there must not send the recovery scan to a wrong place.
 * <pre>
 *  0 magic  4 type  5 shard index  6 (unused)  8 blob id (16)  24 stripe  28 data length  32 sequence (8)  40 data CRC-32C  44 header CRC-32C
 * </pre>
 */
record RecordHeader(byte type, ShardKey key, int length, long sequence, int dataCrc) {
    static final int SIZE = 48;
    static final int MAGIC = 0x4F424A52;   // "OBJR"
    static final byte SHARD = 1;
    static final byte TOMBSTONE = 2;

    /** Bytes the record takes in the file: header, data, and zeros up to the next multiple of 8, where a resynchronising scan looks. */
    static long sizeOnDisk(int length) { return (SIZE + (long) length + 7) & ~7L; }

    long sizeOnDisk() { return sizeOnDisk(length); }

    void writeTo(ByteBuffer b) {
        int start = b.position();
        b.putInt(MAGIC).put(type).put((byte) key.index()).putShort((short) 0);
        b.putLong(key.blob().getMostSignificantBits()).putLong(key.blob().getLeastSignificantBits());
        b.putInt(key.stripe()).putInt(length).putLong(sequence).putInt(dataCrc);
        b.putInt(crc(b.array(), b.arrayOffset() + start, SIZE - 4));
    }

    /** Returns null when these bytes are not an intact header. */
    static RecordHeader readFrom(ByteBuffer b) {
        int start = b.position();
        if (b.remaining() < SIZE || b.getInt(start) != MAGIC) return null;
        if (b.getInt(start + SIZE - 4) != crc(b.array(), b.arrayOffset() + start, SIZE - 4)) return null;
        ShardKey key = new ShardKey(new UUID(b.getLong(start + 8), b.getLong(start + 16)), b.getInt(start + 24), b.get(start + 5) & 0xff);
        return new RecordHeader(b.get(start + 4), key, b.getInt(start + 28), b.getLong(start + 32), b.getInt(start + 40));
    }

    static int crc(byte[] data, int offset, int length) {
        CRC32C c = new CRC32C();
        c.update(data, offset, length);
        return (int) c.getValue();
    }
}
