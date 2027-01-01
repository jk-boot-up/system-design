package com.jkbootup.queue.record;

import java.nio.ByteBuffer;

/** Collects messages into one batch on the producer's side. Not thread-safe: the producer guards it. */
public final class BatchBuilder {
    public static final long NO_PRODUCER = -1;

    private ByteBuffer body;
    private long baseTimestamp, maxTimestamp = Long.MIN_VALUE;
    private int count;

    public BatchBuilder(int initialBytes) {
        body = ByteBuffer.allocate(Math.max(64, initialBytes));
    }

    public BatchBuilder add(long timestamp, byte[] key, byte[] value) {
        if (count == 0) baseTimestamp = timestamp;
        maxTimestamp = Math.max(maxTimestamp, timestamp);
        write(count++, timestamp - baseTimestamp, key, value);
        return this;
    }

    void write(long offsetDelta, long timestampDelta, byte[] key, byte[] value) {
        int k = key == null ? -1 : key.length, v = value == null ? -1 : value.length;
        int need = Varint.size(offsetDelta) + Varint.size(timestampDelta) + Varint.size(k) + Math.max(k, 0) + Varint.size(v) + Math.max(v, 0);
        if (body.remaining() < need) body = ByteBuffer.allocate(Math.max(body.capacity() * 2, body.position() + need)).put(body.flip());
        Varint.put(body, offsetDelta);
        Varint.put(body, timestampDelta);
        Varint.put(body, k);
        if (k > 0) body.put(key);
        Varint.put(body, v);
        if (v > 0) body.put(value);
    }

    public int count() { return count; }

    public int sizeInBytes() { return Batch.HEADER + body.position(); }

    public ByteBuffer build(Compression compression, long producerId, int baseSequence) {
        if (count == 0) throw new IllegalStateException("an empty batch");
        return finish(compression, baseTimestamp, maxTimestamp, producerId, baseSequence, count - 1, count);
    }

    ByteBuffer finish(Compression compression, long baseTime, long maxTime, long producerId, int baseSequence, int lastOffsetDelta, int records) {
        byte[] payload = body.array();
        int length = body.position();
        if (compression == Compression.DEFLATE) {
            payload = compression.pack(payload, length);
            length = payload.length;
        }
        ByteBuffer out = ByteBuffer.allocate(Batch.HEADER + length);
        out.putLong(0).putInt(Batch.HEADER - Batch.PREFIX + length).putInt(-1).put(Batch.MAGIC).putInt(0);
        out.putShort((short) compression.ordinal()).putInt(lastOffsetDelta).putLong(baseTime).putLong(maxTime);
        out.putLong(producerId).putInt(baseSequence).putInt(records).put(payload, 0, length).flip();
        out.putInt(Batch.CRC_AT, Batch.crc(out));
        return out;
    }
}
