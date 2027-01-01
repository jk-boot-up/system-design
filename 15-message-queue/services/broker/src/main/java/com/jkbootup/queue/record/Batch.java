package com.jkbootup.queue.record;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32C;

/**
 * A view of one record batch: the unit that is sent, checked, stored, replicated and fetched. The bytes are the same on the network and on
 * disk, which is what lets the broker send a file region to a socket without touching it.
 *
 * <pre>
 *  0 baseOffset      8   written by the leader
 *  8 length          4   bytes that follow this field
 * 12 leaderEpoch     4   written by the leader
 * 16 magic           1
 * 17 crc32c          4   over everything from byte 21 to the end
 * 21 attributes      2   lowest bits: compression
 * 23 lastOffsetDelta 4
 * 27 baseTimestamp   8
 * 35 maxTimestamp    8
 * 43 producerId      8   -1 when the producer is not idempotent
 * 51 baseSequence    4
 * 55 recordCount     4
 * 59 records
 * </pre>
 *
 * The leader fills in the offset and the epoch, and these two lie <em>before</em> the checksum. The checksum the producer computed
 * therefore stays valid from the producer's memory to the consumer's, and a flipped bit anywhere on the way is found.
 */
public final class Batch {
    public static final int HEADER = 59;
    public static final int PREFIX = 12;                    // baseOffset and length: enough to know where the next batch starts
    static final byte MAGIC = 1;
    static final int CRC_AT = 17, CRC_FROM = 21;

    private final ByteBuffer b;                             // position 0 is the start of the batch

    private Batch(ByteBuffer b) {
        this.b = b;
    }

    /** The batch at the buffer's position, or null when the buffer does not hold all of it. The position does not move. */
    public static Batch at(ByteBuffer buffer) {
        if (buffer.remaining() < PREFIX) return null;
        int size = sizeAt(buffer, buffer.position());
        if (buffer.remaining() < size) return null;
        return new Batch(buffer.slice(buffer.position(), size));
    }

    /** All complete batches in the buffer; a cut-off batch at the end is normal in a fetch response and is left out. */
    public static List<Batch> all(ByteBuffer buffer) {
        var out = new ArrayList<Batch>();
        ByteBuffer rest = buffer.duplicate();
        for (Batch x = at(rest); x != null; x = at(rest)) {
            out.add(x);
            rest.position(rest.position() + x.size());
        }
        return out;
    }

    public static int sizeAt(ByteBuffer buffer, int position) {
        int length = buffer.getInt(position + 8);
        if (length < HEADER - PREFIX || length > Integer.MAX_VALUE - PREFIX) throw new CorruptBatchException("impossible batch length " + length);
        return length + PREFIX;
    }

    /** The last offset of the batch whose header is at this position, without building a view: used in the scans of the index. */
    public static long lastOffsetAt(ByteBuffer buffer, int position) {
        return buffer.getLong(position) + buffer.getInt(position + 23);
    }

    public static long maxTimestampAt(ByteBuffer buffer, int position) {
        return buffer.getLong(position + 35);
    }

    public int size() { return b.capacity(); }
    public long baseOffset() { return b.getLong(0); }
    public int leaderEpoch() { return b.getInt(12); }
    public int lastOffsetDelta() { return b.getInt(23); }
    public long lastOffset() { return baseOffset() + lastOffsetDelta(); }
    public long nextOffset() { return lastOffset() + 1; }
    public long baseTimestamp() { return b.getLong(27); }
    public long maxTimestamp() { return b.getLong(35); }
    public long producerId() { return b.getLong(43); }
    public int baseSequence() { return b.getInt(51); }
    public int recordCount() { return b.getInt(55); }
    public Compression compression() { return Compression.values()[b.getShort(21) & 7]; }
    public ByteBuffer bytes() { return b.duplicate().clear(); }

    /** Sequences count records and wrap to zero after the largest int. */
    public int lastSequence() { return baseSequence() + lastOffsetDelta() & Integer.MAX_VALUE; }

    /** Written by the leader just before the append. The checksum does not cover these fields. */
    public void place(long baseOffset, int leaderEpoch) {
        b.putLong(0, baseOffset).putInt(12, leaderEpoch);
    }

    /** Throws when the bytes are not what the producer built. */
    public void verify() {
        if (b.get(16) != MAGIC) throw new CorruptBatchException("unknown batch format " + b.get(16));
        if (b.getInt(CRC_AT) != crc(b)) throw new CorruptBatchException("checksum mismatch at offset " + baseOffset());
        if (lastOffsetDelta() < 0 || recordCount() < 0 || recordCount() > lastOffsetDelta() + 1 || (b.getShort(21) & 7) >= Compression.values().length)
            throw new CorruptBatchException("impossible header at offset " + baseOffset());
    }

    static int crc(ByteBuffer batch) {
        var crc = new CRC32C();
        crc.update(batch.slice(CRC_FROM, batch.capacity() - CRC_FROM));
        return (int) crc.getValue();
    }

    public List<Message> messages() {
        ByteBuffer in = b.slice(HEADER, size() - HEADER);
        if (compression() == Compression.DEFLATE) {
            byte[] packed = new byte[in.remaining()];
            in.get(packed);
            in = ByteBuffer.wrap(Compression.unpack(packed));
        }
        var out = new ArrayList<Message>(Math.min(recordCount(), in.remaining()));
        try {
            for (int i = 0; i < recordCount(); i++) {
                long offset = baseOffset() + Varint.get(in);
                long timestamp = baseTimestamp() + Varint.get(in);
                out.add(new Message(offset, timestamp, bytes(in), bytes(in)));
            }
        } catch (java.nio.BufferUnderflowException e) {
            throw new CorruptBatchException("records end early at offset " + baseOffset());
        }
        return out;
    }

    private static byte[] bytes(ByteBuffer in) {
        long length = Varint.get(in);
        if (length < 0) return null;
        if (length > in.remaining()) throw new CorruptBatchException("a field is longer than its batch");
        byte[] out = new byte[(int) length];
        in.get(out);
        return out;
    }

    /**
     * The same batch with only some of its messages: used by compaction. Offsets, sequence numbers and the last offset stay, so a follower
     * and a consumer see the same batch borders as before, only with holes inside.
     */
    public Batch keeping(List<Message> kept) {
        var body = new BatchBuilder(256);
        for (Message m : kept) body.write(m.offset() - baseOffset(), m.timestamp() - baseTimestamp(), m.key(), m.value());
        ByteBuffer made = body.finish(compression(), baseTimestamp(), maxTimestamp(), producerId(), baseSequence(), lastOffsetDelta(), kept.size());
        var out = new Batch(made);
        out.place(baseOffset(), leaderEpoch());
        return out;
    }
}
