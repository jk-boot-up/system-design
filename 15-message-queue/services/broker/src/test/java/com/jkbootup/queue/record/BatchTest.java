package com.jkbootup.queue.record;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class BatchTest {

    @ParameterizedTest
    @EnumSource(Compression.class)
    void whatGoesInComesOut(Compression compression) {
        var random = new Random(1);
        for (int round = 0; round < 200; round++) {
            var builder = new BatchBuilder(16);
            var expected = new ArrayList<Message>();
            long time = 1_700_000_000_000L;
            for (int i = 0, n = 1 + random.nextInt(40); i < n; i++) {
                time += random.nextInt(2000) - 1000;        // clocks of producers do go back
                byte[] key = random.nextInt(4) == 0 ? null : random(random, 20), value = random.nextInt(8) == 0 ? null : random(random, 300);
                builder.add(time, key, value);
                expected.add(new Message(5000 + i, time, key, value));
            }
            Batch b = Batch.at(builder.build(compression, 7, 12));
            b.place(5000, 3);
            b.verify();
            assertEquals(5000 + expected.size() - 1, b.lastOffset());
            assertEquals(expected.stream().mapToLong(Message::timestamp).max().orElseThrow(), b.maxTimestamp());
            assertSame(expected, b.messages());
        }
    }

    @Test
    void placingABatchDoesNotTouchTheChecksum() {
        Batch b = Batch.at(new BatchBuilder(64).add(1, null, "x".getBytes()).build(Compression.NONE, -1, 0));
        b.place(Long.MAX_VALUE / 2, 99);
        b.verify();
        assertEquals(99, b.leaderEpoch());
    }

    @Test
    void everyFlippedBitBehindTheHeaderPrefixIsFound() {
        ByteBuffer good = new BatchBuilder(64).add(1, "key".getBytes(), "a value".getBytes()).build(Compression.NONE, 9, 4);
        for (int at = 16; at < good.limit(); at++) for (int bit = 0; bit < 8; bit++) {
            byte[] copy = good.array().clone();
            copy[at] ^= (byte) (1 << bit);
            Batch b = Batch.at(ByteBuffer.wrap(copy));
            assertThrows(CorruptBatchException.class, b::verify, "byte " + at + " bit " + bit);
        }
    }

    @Test
    void aCutOffBatchIsNotABatch() {
        ByteBuffer good = new BatchBuilder(64).add(1, null, new byte[50]).build(Compression.NONE, -1, 0);
        for (int length = 0; length < good.limit(); length++) assertNull(Batch.at(good.slice(0, length)));
        ByteBuffer two = ByteBuffer.allocate(good.limit() * 2 - 1).put(good.duplicate()).put(good.slice(0, good.limit() - 1)).flip();
        assertEquals(1, Batch.all(two).size());
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 1, 63, 64, -64, -65, Integer.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE})
    void varintsKeepEveryValueAndKnowTheirSize(long value) {
        ByteBuffer b = ByteBuffer.allocate(10);
        Varint.put(b, value);
        assertEquals(Varint.size(value), b.position());
        assertEquals(value, Varint.get(b.flip()));
    }

    @Test
    void aBombIsNotUnpacked() {
        var builder = new BatchBuilder(1 << 20);
        for (int i = 0; i < 70; i++) builder.add(0, null, new byte[1 << 20]);
        Batch b = Batch.at(builder.build(Compression.DEFLATE, -1, 0));
        assertTrue(b.size() < 1 << 20, "70 MB of zeros become " + b.size() + " bytes");
        assertThrows(CorruptBatchException.class, b::messages);
    }

    private static byte[] random(Random r, int most) {
        byte[] out = new byte[r.nextInt(most)];
        r.nextBytes(out);
        return out;
    }

    static void assertSame(List<Message> expected, List<Message> actual) {
        assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i).offset(), actual.get(i).offset());
            assertEquals(expected.get(i).timestamp(), actual.get(i).timestamp());
            assertArrayEquals(expected.get(i).key(), actual.get(i).key());
            assertArrayEquals(expected.get(i).value(), actual.get(i).value());
        }
    }
}
