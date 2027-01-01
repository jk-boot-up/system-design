package com.jkbootup.exchange.ring;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(60)
class RingsTest {
    @Test
    void oneWriterOneReaderKeepEveryRecordInOrder() throws Exception {
        SpscRing ring = new SpscRing(16, 256);
        int n = 2_000_000;
        Thread writer = Thread.ofPlatform().start(() -> {
            ByteBuffer b = ring.view();
            for (long i = 0; i < n; i++) {
                int at;
                while ((at = ring.claim()) < 0) Thread.yield();
                b.putLong(at, i).putLong(at + 8, ~i);
                ring.publish();
            }
        });
        ByteBuffer b = ring.view();
        for (long i = 0; i < n; ) {
            int got = ring.available();
            if (got == 0) Thread.yield();
            for (int k = 0; k < got; k++, i++) {
                int at = ring.offset(k);
                if (b.getLong(at) != i || b.getLong(at + 8) != ~i) throw new AssertionError("record " + i + " is " + b.getLong(at));
            }
            ring.release(got);
        }
        writer.join();
        assertThat(ring.depth()).isZero();
    }

    @Test
    void aFullRingSaysSoAndHasRoomAgainAfterARelease() {
        SpscRing ring = new SpscRing(8, 4);
        for (int i = 0; i < 4; i++) {
            assertThat(ring.claim()).isEqualTo(i * 8);
            ring.publish();
        }
        assertThat(ring.claim()).isEqualTo(-1);
        assertThat(ring.available()).isEqualTo(4);
        ring.release(1);
        assertThat(ring.claim()).isZero();
    }

    @Test
    void manyWritersLoseNothingAndEachKeepsItsOwnOrder() throws Exception {
        MpscRing ring = new MpscRing(16, 512);
        int writers = 4, each = 300_000;
        List<Thread> threads = new ArrayList<>();
        for (int w = 0; w < writers; w++) {
            long id = w;
            threads.add(Thread.ofPlatform().start(() -> {
                ByteBuffer b = ring.view();
                for (long i = 0; i < each; i++) {
                    long t;
                    while ((t = ring.claim()) < 0) Thread.yield();
                    int at = ring.offset(t);
                    b.putLong(at, id).putLong(at + 8, i);
                    ring.publish(t);
                }
            }));
        }
        long[] next = new long[writers];
        ByteBuffer b = ring.view();
        for (int seen = 0; seen < writers * each; ) {
            int at = ring.peek();
            if (at < 0) { Thread.yield(); continue; }
            int w = (int) b.getLong(at);
            if (b.getLong(at + 8) != next[w]++) throw new AssertionError("writer " + w + " out of order");
            ring.release();
            seen++;
        }
        for (Thread t : threads) t.join();
        assertThat(next).containsOnly(each);
        assertThat(ring.peek()).isEqualTo(-1);
    }

    @Test
    void theReaderWaitsForATicketThatIsTakenButNotWritten() {
        MpscRing ring = new MpscRing(8, 4);
        long slow = ring.claim(), quick = ring.claim();
        ring.publish(quick);
        assertThat(ring.peek()).as("the earlier ticket comes first").isEqualTo(-1);
        ring.publish(slow);
        assertThat(ring.peek()).isEqualTo(ring.offset(slow));
    }

    @Test
    void capacitiesMustBePowersOfTwo() {
        assertThatThrownBy(() -> new SpscRing(8, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MpscRing(8, 100)).isInstanceOf(IllegalArgumentException.class);
    }
}
