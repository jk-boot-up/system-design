package com.jkbootup.search.core.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.search.core.text.Analyzer;
import com.jkbootup.search.core.text.Token;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class SegmentTest {
    @Test void everyBitWidthComesBackUnchanged() {
        SplittableRandom r = new SplittableRandom(1);
        for (int width = 0; width <= 32; width++) {
            int[] in = new int[BitPacking.BLOCK], out = new int[BitPacking.BLOCK];
            for (int i = 0; i < in.length; i++) in[i] = width == 0 ? 0 : (int) (r.nextLong() & (1L << width) - 1);
            if (width > 0) in[17] |= 1 << width - 1;
            ByteSink sink = new ByteSink(8);
            assertThat(BitPacking.width(in)).isEqualTo(width);
            BitPacking.pack(in, width, sink);
            assertThat(sink.size()).isEqualTo(BitPacking.bytes(width));
            BitPacking.unpack(sink.toBuffer(), 0, width, out);
            assertThat(out).isEqualTo(in);
        }
    }

    /** The slow and obvious inverted index, to compare with. */
    private static TreeMap<String, TreeMap<Integer, List<Integer>>> obvious(List<PageDoc> docs) {
        TreeMap<String, TreeMap<Integer, List<Integer>>> all = new TreeMap<>();
        for (int d = 0; d < docs.size(); d++) {
            List<Token> title = Analyzer.analyze(docs.get(d).title());
            for (Token t : title) all.computeIfAbsent(t.term(), k -> new TreeMap<>()).computeIfAbsent(d, k -> new ArrayList<>()).add(t.position());
            int base = (title.isEmpty() ? 0 : title.getLast().position()) + SegmentWriter.TITLE_GAP;
            for (Token t : Analyzer.analyze(docs.get(d).body())) all.computeIfAbsent(t.term(), k -> new TreeMap<>()).computeIfAbsent(d, k -> new ArrayList<>()).add(base + t.position());
        }
        return all;
    }

    private static void sameContent(Segment s, List<PageDoc> docs) {
        var expected = obvious(docs);
        int words = 0;
        for (int t = 0; t < s.termCount(); t++) {
            if (s.term(t).startsWith("site:")) continue;
            words++;
            var pages = expected.get(s.term(t));
            PostingsCursor c = s.cursor(t);
            int[] pos = new int[2000];
            for (var e : pages.entrySet()) {
                assertThat(c.next()).isEqualTo(e.getKey());
                if (e.getKey() % 3 == 0) continue;                // positions of some pages are never read, as in a real search
                assertThat(c.positionCount()).isEqualTo(e.getValue().size());
                if (e.getKey() % 3 == 1) continue;                // counted but not read
                int n = c.positions(pos);
                assertThat(java.util.Arrays.stream(pos, 0, n).boxed().toList()).isEqualTo(e.getValue());
            }
            assertThat(c.next()).isEqualTo(PostingsCursor.END);
        }
        assertThat(words).isEqualTo(expected.size());
    }

    @Test void holdsExactlyWhatTheObviousIndexHolds() {
        List<PageDoc> docs = Pages.generated(1500);
        Segment s = SegmentWriter.build(docs);
        s.verify();
        sameContent(s, docs);
        for (int d = 0; d < docs.size(); d += 97) assertThat(s.page(d)).isEqualTo(docs.get(d));
    }

    @Test void advanceEqualsSteppingAndUnpacksFarFewerBlocks() {
        Segment s = SegmentWriter.build(Pages.generated(3000));
        SplittableRandom r = new SplittableRandom(7);
        int t = s.find("the");
        for (int round = 0; round < 50; round++) {
            PostingsCursor jump = s.cursor(t), step = s.cursor(t);
            int target = 0;
            while (jump.doc() != PostingsCursor.END) {
                target += 1 + r.nextInt(round * 20 + 1);
                while (step.doc() < target) step.next();
                assertThat(jump.advance(target)).isEqualTo(step.doc());
                if (jump.doc() != PostingsCursor.END) assertThat(jump.tf()).isEqualTo(step.tf());
            }
        }
        PostingsCursor far = s.cursor(t);
        far.advance(2500);
        assertThat(far.unpacked()).isEqualTo(1);
    }

    @Test void blockLimitsAreNeverTooLow() {
        Segment s = SegmentWriter.build(Pages.generated(2000));
        for (int t = 0; t < s.termCount(); t += 7) {
            PostingsCursor c = s.cursor(t);
            for (int d = c.next(); d != PostingsCursor.END; d = c.next()) {
                assertThat(c.lookAt(d)).isTrue();
                assertThat(c.boundLastDoc()).isGreaterThanOrEqualTo(d);
                assertThat(c.boundMaxTf()).isGreaterThanOrEqualTo(c.tf());
                assertThat(c.boundMinLength()).isLessThanOrEqualTo(s.length(d));
            }
        }
    }

    @Test void mergingEqualsBuildingTheRemainingPagesAnew() {
        List<PageDoc> docs = Pages.generated(900);
        List<SegmentWriter.Source> parts = new ArrayList<>();
        List<PageDoc> remaining = new ArrayList<>();
        SplittableRandom r = new SplittableRandom(3);
        for (int from = 0; from < 900; from += 300) {
            long[] dead = null;
            for (int i = 0; i < 300; i++) if (r.nextInt(4) == 0) dead = Bits.with(dead, i, 300); else remaining.add(docs.get(from + i));
            parts.add(new SegmentWriter.Source(SegmentWriter.build(docs.subList(from, from + 300)), dead));
        }
        Segment merged = SegmentWriter.merge(parts), fresh = SegmentWriter.build(remaining);
        assertThat(merged.bytes()).isEqualTo(fresh.bytes());     // byte for byte
    }

    @Test void everyFlippedByteIsNoticed() {
        ByteBuffer good = SegmentWriter.build(Pages.generated(30)).bytes();
        SplittableRandom r = new SplittableRandom(5);
        for (int i = 0; i < 200; i++) {
            byte[] bad = new byte[good.limit()];
            good.duplicate().get(bad);
            bad[r.nextInt(bad.length)] ^= (byte) (1 << r.nextInt(8));
            assertThatThrownBy(() -> new Segment(ByteBuffer.wrap(bad)).verify()).isInstanceOf(RuntimeException.class);
        }
    }

    @Test void pagesWithoutWordsAreAllowed() {
        Segment s = SegmentWriter.build(List.of(Pages.page("a", ""), Pages.page("b", "wick")));
        assertThat(s.pageCount()).isEqualTo(2);
        assertThat(s.length(0)).isZero();
        assertThat(s.cursor(s.find("wick")).next()).isEqualTo(1);
    }
}
