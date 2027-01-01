package com.jkbootup.exchange.core;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The hand-written structures against the ones of the JDK. */
class StructuresTest {
    @Test
    void bitmapAnswersLikeATreeSet() {
        SplittableRandom r = new SplittableRandom(7);
        PriceBitmap b = new PriceBitmap();
        TreeSet<Integer> t = new TreeSet<>();
        for (int i = 0; i < 300_000; i++) {
            int p = r.nextInt(10) < 3 ? r.nextInt(PriceBitmap.SIZE) : 30_000 + r.nextInt(300);
            if (r.nextInt(10) < 5) { b.set(p); t.add(p); } else { b.clear(p); t.remove(p); }
            int q = r.nextInt(-2, PriceBitmap.SIZE + 2);
            Integer above = t.ceiling(q), below = t.floor(q);
            assertThat(b.atOrAbove(q)).isEqualTo(above == null ? -1 : above);
            assertThat(b.atOrBelow(q)).isEqualTo(below == null ? -1 : below);
        }
    }

    @Test
    void bitmapHandlesBothEnds() {
        PriceBitmap b = new PriceBitmap();
        assertThat(b.atOrAbove(0)).isEqualTo(-1);
        b.set(0);
        b.set(PriceBitmap.SIZE - 1);
        assertThat(b.atOrAbove(1)).isEqualTo(PriceBitmap.SIZE - 1);
        assertThat(b.atOrBelow(PriceBitmap.SIZE - 2)).isZero();
    }

    @Test
    void mapAnswersLikeAHashMapWhileEntriesComeAndGo() {
        SplittableRandom r = new SplittableRandom(11);
        LongLongMap m = new LongLongMap(500);
        Map<Long, Long> h = new HashMap<>();
        for (int i = 0; i < 400_000; i++) {
            long k = r.nextLong(1, 900);
            if (h.size() < 500 && r.nextBoolean()) { m.put(k, i); h.put(k, (long) i); } else { m.remove(k); h.remove(k); }
            long q = r.nextLong(1, 900);
            assertThat(m.get(q)).isEqualTo(h.getOrDefault(q, LongLongMap.MISSING));
            assertThat(m.size()).isEqualTo(h.size());
        }
    }

    @Test
    void mapRefusesKeyZeroBecauseZeroMeansEmpty() {
        assertThatThrownBy(() -> new LongLongMap(4).put(0, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dedupWindowForgetsTheOldestFirst() {
        DedupWindow w = new DedupWindow(3);
        for (int i = 1; i <= 4; i++) w.remember(DedupWindow.key(1, i), i * 10L);
        assertThat(w.find(DedupWindow.key(1, 1))).isEqualTo(LongLongMap.MISSING);
        assertThat(w.find(DedupWindow.key(1, 2))).isEqualTo(20);
        assertThat(w.keyAt(0)).isEqualTo(DedupWindow.key(1, 2));
        assertThat(w.size()).isEqualTo(3);
    }

    @Test
    void dedupKeysOfNegativeReferencesDoNotTouchOtherAccounts() {
        assertThat(DedupWindow.key(3, -1)).isNotEqualTo(DedupWindow.key(2, -1)).isNotEqualTo(DedupWindow.key(3, 1));
        assertThat(DedupWindow.key(3, -1) >>> 32).isEqualTo(3);
    }

    @Test
    void aRecordSurvivesTheTripAndAFlippedBitIsNoticed() {
        Crc crc = new Crc();
        ByteBuffer b = ByteBuffer.allocateDirect(200);
        Command c = Command.order(7, 42, 3, Rules.SELL, Rules.IOC, 10_050, 300), d = new Command();
        c.seq = 99; c.ts = 5; c.epoch = 4;
        c.encode(b, 64, crc);
        assertThat(d.decode(b, 64, crc)).isTrue();
        assertThat(d).usingRecursiveComparison().isEqualTo(c);
        b.put(64 + 41, (byte) (b.get(64 + 41) ^ 1));
        assertThat(d.decode(b, 64, crc)).isFalse();
    }

    @Test
    void thePublicFeedKeepsNegativeSymbolsOfCashDeposits() {
        Crc crc = new Crc();
        ByteBuffer b = ByteBuffer.allocateDirect(80);
        Event e = new Event(), f = new Event();
        e.type = Event.DEPOSITED; e.symbol = Rules.CASH; e.otherOrderId = 1L << 40; e.eventSeq = 3;
        e.encode(b, 0, crc);
        assertThat(f.decode(b, 0, crc)).isTrue();
        assertThat(f).usingRecursiveComparison().isEqualTo(e);
    }
}
