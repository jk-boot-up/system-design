package com.jkbootup.search.core.index;

import com.jkbootup.search.core.text.Analyzer;
import com.jkbootup.search.core.text.SimHash;
import com.jkbootup.search.core.text.Token;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Builds one immutable segment. Layout of the bytes:
 *
 * <pre>
 *   header      magic, version, page count, term count, start of every section
 *   postings    per term: blocks of 128 page numbers and frequencies, bit-packed; the rest as varints
 *   skips       per term: one entry of 20 bytes for each block (last page, two offsets, largest frequency, shortest page)
 *   positions   per term and page: number of positions, then gaps
 *   dictionary  sorted terms, each sharing its beginning with the term before
 *   pages       page id, weighted length, fingerprint, start of the stored text
 *   stored      address, title and text of each page, compressed
 *   checksum    CRC-32 of everything before
 * </pre>
 */
public final class SegmentWriter {
    static final int MAGIC = 0x4a4b5345, VERSION = 1, HEADER = 11 * 4, SKIP_ENTRY = 20;
    /** A word in the title counts as much as this many in the body. */
    public static final int TITLE_WEIGHT = 3;
    /** Positions of the body start this far behind the title, so no phrase matches across the border. */
    public static final int TITLE_GAP = 100;

    private final ByteSink postings = new ByteSink(1 << 16), skips = new ByteSink(1 << 12), positions = new ByteSink(1 << 16);
    private final ByteSink dictionary = new ByteSink(1 << 14), pages = new ByteSink(1 << 12), stored = new ByteSink(1 << 16);
    private final int[] lengths;
    private int pageCount, termCount;
    private String previousTerm = "";

    // the term being written
    private final int[] gaps = new int[BitPacking.BLOCK], freqs = new int[BitPacking.BLOCK];
    private int inBlock, df, lastDoc, blockMaxTf, blockMinLength, postingsStart, skipsStart, positionsStart, blockPositions;

    SegmentWriter(int expectedPages) { lengths = new int[expectedPages]; }

    // ---------- from pages ----------

    /** Analyses the pages and inverts them: from "page to words" to "word to pages". */
    public static Segment build(Collection<PageDoc> docs) {
        SegmentWriter w = new SegmentWriter(docs.size());
        Map<String, TermBuffer> terms = new HashMap<>();
        int doc = 0;
        for (PageDoc d : docs) {
            List<Token> title = Analyzer.analyze(d.title()), body = Analyzer.analyze(d.body());
            for (Token t : title) terms.computeIfAbsent(t.term(), k -> new TermBuffer()).add(doc, t.position(), TITLE_WEIGHT);
            int base = (title.isEmpty() ? 0 : title.getLast().position()) + TITLE_GAP;
            for (Token t : body) terms.computeIfAbsent(t.term(), k -> new TermBuffer()).add(doc, base + t.position(), 1);
            // The site is an ordinary term with a colon in it, which no word can have. "site:" filters then need no code of their own.
            terms.computeIfAbsent("site:" + d.site(), k -> new TermBuffer()).add(doc, 0, 1);
            w.addPage(d.pageId(), title.size() * TITLE_WEIGHT + body.size(), SimHash.of(body), compress(d));
            doc++;
        }
        for (Map.Entry<String, TermBuffer> e : new TreeMap<>(terms).entrySet()) {
            w.startTerm(e.getKey());
            e.getValue().writeTo(w);
            w.endTerm();
        }
        return new Segment(w.finish());
    }

    /** Postings of one term while the segment is built: [page, weighted frequency, number of positions, positions…] in one int array. */
    private static final class TermBuffer {
        private int[] data = new int[8];
        private int size, open = -1;

        void add(int doc, int position, int weight) {
            if (size + 4 > data.length) data = Arrays.copyOf(data, data.length * 2);
            if (open < 0 || data[open] != doc) { open = size; data[size++] = doc; data[size++] = 0; data[size++] = 0; }
            data[open + 1] += weight;
            data[open + 2]++;
            data[size++] = position;
        }

        void writeTo(SegmentWriter w) {
            for (int i = 0; i < size; i += 3 + data[i + 2]) w.addPosting(data[i], data[i + 1], data, i + 3, data[i + 2]);
        }
    }

    // ---------- the parts, also used when merging ----------

    void addPage(long pageId, int length, long fingerprint, byte[] compressed) {
        lengths[pageCount++] = length;
        pages.i64(pageId);
        pages.i32(length);
        pages.i64(fingerprint);
        pages.i32(stored.size());
        stored.bytes(compressed, 0, compressed.length);
    }

    void startTerm(String term) {
        if (term.compareTo(previousTerm) <= 0 && termCount > 0) throw new IllegalStateException("terms must arrive sorted");
        int shared = 0, max = Math.min(term.length(), previousTerm.length());
        while (shared < max && term.charAt(shared) == previousTerm.charAt(shared)) shared++;
        if (shared > 0 && Character.isHighSurrogate(term.charAt(shared - 1))) shared--;       // never cut a character in two
        dictionary.varint(shared);
        dictionary.text(term.substring(shared));
        previousTerm = term;
        df = 0; inBlock = 0; lastDoc = -1; blockMaxTf = 0; blockMinLength = Integer.MAX_VALUE;
        postingsStart = postings.size(); skipsStart = skips.size(); positionsStart = positions.size(); blockPositions = 0;
    }

    void addPosting(int doc, int tf, int[] pos, int from, int count) {
        gaps[inBlock] = doc - lastDoc - 1;                       // consecutive pages give zeros, and zeros need no bits at all
        freqs[inBlock] = tf - 1;
        lastDoc = doc;
        blockMaxTf = Math.max(blockMaxTf, tf);
        blockMinLength = Math.min(blockMinLength, lengths[doc]);
        positions.varint(count);
        int before = 0;
        for (int i = from; i < from + count; i++) { positions.varint(pos[i] - before); before = pos[i]; }
        df++;
        if (++inBlock == BitPacking.BLOCK) flushBlock();
    }

    private void flushBlock() {
        int start = postings.size() - postingsStart;
        if (inBlock == BitPacking.BLOCK) {
            int g = BitPacking.width(gaps), f = BitPacking.width(freqs);
            postings.u8(g);
            postings.u8(f);
            BitPacking.pack(gaps, g, postings);
            BitPacking.pack(freqs, f, postings);
        } else {
            for (int i = 0; i < inBlock; i++) { postings.varint(gaps[i]); postings.varint(freqs[i]); }
        }
        skips.i32(lastDoc);
        skips.i32(start);
        skips.i32(blockPositions);
        skips.i32(blockMaxTf);
        skips.i32(blockMinLength);
        blockPositions = positions.size() - positionsStart;
        inBlock = 0; blockMaxTf = 0; blockMinLength = Integer.MAX_VALUE;
    }

    void endTerm() {
        if (inBlock > 0) flushBlock();
        dictionary.varint(df);
        dictionary.i32(postingsStart);
        dictionary.i32(skipsStart);
        dictionary.i32(positionsStart);
        termCount++;
    }

    ByteBuffer finish() {
        ByteSink[] sections = {postings, skips, positions, dictionary, pages, stored};
        ByteSink out = new ByteSink(HEADER + Arrays.stream(sections).mapToInt(ByteSink::size).sum() + 4);
        out.i32(MAGIC); out.i32(VERSION); out.i32(pageCount); out.i32(termCount);
        int at = HEADER;
        for (ByteSink s : sections) { out.i32(at); at = Math.addExact(at, s.size()); }
        out.i32(at);
        for (ByteSink s : sections) out.append(s);
        CRC32 crc = new CRC32();
        crc.update(out.array(), 0, out.size());
        out.i32((int) crc.getValue());
        return out.toBuffer();
    }

    static byte[] compress(PageDoc d) {
        ByteSink raw = new ByteSink(d.body().length() + 200);
        raw.i64(d.crawledAt());
        raw.text(d.url()); raw.text(d.site()); raw.text(d.title()); raw.text(d.body());
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(raw.array(), 0, raw.size());
            deflater.finish();
            byte[] buffer = new byte[raw.size() + 64];
            int n = deflater.deflate(buffer);
            while (!deflater.finished()) { buffer = Arrays.copyOf(buffer, buffer.length * 2); n += deflater.deflate(buffer, n, buffer.length - n); }
            ByteSink out = new ByteSink(n + 8);
            out.i32(raw.size());
            out.i32(n);
            out.bytes(buffer, 0, n);
            return Arrays.copyOf(out.array(), out.size());
        } finally {
            deflater.end();
        }
    }

    // ---------- merging ----------

    /** A segment and the pages of it that were deleted when the merge began. */
    public record Source(Segment segment, long[] dead) { }

    /**
     * Joins segments and leaves deleted pages out for good. Nothing is analysed again: the postings are read in order and written with new page
     * numbers, which is why merging is much cheaper than indexing.
     */
    public static Segment merge(List<Source> sources) {
        int[][] renumber = new int[sources.size()][];
        int total = 0;
        for (int s = 0; s < sources.size(); s++) {
            Segment seg = sources.get(s).segment();
            renumber[s] = new int[seg.pageCount()];
            for (int d = 0; d < seg.pageCount(); d++) renumber[s][d] = Bits.get(sources.get(s).dead(), d) ? -1 : total++;
        }
        SegmentWriter w = new SegmentWriter(total);
        for (int s = 0; s < sources.size(); s++) {
            Segment seg = sources.get(s).segment();
            for (int d = 0; d < seg.pageCount(); d++)
                if (renumber[s][d] >= 0) w.addPage(seg.pageId(d), seg.length(d), seg.fingerprint(d), seg.storedBytes(d));
        }
        TreeMap<String, List<int[]>> where = new TreeMap<>();     // term to (source, number of the term there)
        for (int s = 0; s < sources.size(); s++) {
            Segment seg = sources.get(s).segment();
            for (int t = 0; t < seg.termCount(); t++) where.computeIfAbsent(seg.term(t), k -> new ArrayList<>(2)).add(new int[] {s, t});
        }
        int[] pos = new int[64];
        for (Map.Entry<String, List<int[]>> e : where.entrySet()) {
            boolean open = false;
            for (int[] at : e.getValue()) {
                PostingsCursor c = sources.get(at[0]).segment().cursor(at[1]);
                int[] map = renumber[at[0]];
                for (int d = c.next(); d != PostingsCursor.END; d = c.next()) {
                    if (map[d] < 0) continue;
                    if (!open) { w.startTerm(e.getKey()); open = true; }     // a term whose every page is gone disappears
                    int n = c.positionCount();
                    if (n > pos.length) pos = new int[n * 2];
                    c.positions(pos);
                    w.addPosting(map[d], c.tf(), pos, 0, n);
                }
            }
            if (open) w.endTerm();
        }
        return new Segment(w.finish());
    }
}
