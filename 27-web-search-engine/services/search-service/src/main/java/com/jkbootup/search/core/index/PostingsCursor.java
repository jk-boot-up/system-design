package com.jkbootup.search.core.index;

import java.nio.ByteBuffer;

/**
 * Walks the pages of one term in increasing order. {@link #advance} is what makes a search fast: it looks only at the skip entries, 20 bytes for every
 * 128 pages, and unpacks just the block that can hold the target.
 */
public final class PostingsCursor {
    public static final int END = Integer.MAX_VALUE;

    private final ByteBuffer in;
    private final int postings, skips, positions, df, blocks;
    private final int[] docs = new int[BitPacking.BLOCK], freqs = new int[BitPacking.BLOCK];
    private int block = -1, index, size, doc = -1;
    private int boundBlock;                                       // the block looked at for its bound; may be ahead of the unpacked one
    private int positionAt, positionIndex;
    /** Blocks unpacked so far: the honest measure of work, shown by the benchmark and the API. */
    private int unpacked;

    PostingsCursor(ByteBuffer in, int postings, int skips, int positions, int df) {
        this.in = in; this.postings = postings; this.skips = skips; this.positions = positions; this.df = df;
        this.blocks = (df + BitPacking.BLOCK - 1) / BitPacking.BLOCK;
    }

    public int df() { return df; }
    public int doc() { return doc; }
    public int tf() { return freqs[index] + 1; }
    public int unpacked() { return unpacked; }

    private int skip(int b, int field) { return in.getInt(skips + b * SegmentWriter.SKIP_ENTRY + field * 4); }

    public int next() {
        if (doc == END) return END;
        if (++index < size) return doc = docs[index];
        if (block + 1 >= blocks) return doc = END;
        unpack(block + 1);
        return doc = docs[0];
    }

    /** Moves to the first page that is at least {@code target}. Never moves back. */
    public int advance(int target) {
        if (doc >= target) return doc;
        if (block < 0 || docs[size - 1] < target) {
            int b = findBlock(Math.max(block + 1, 0), target);
            if (b >= blocks) { return doc = END; }
            unpack(b);
        }
        int lo = index, hi = size - 1;                            // the target is known to be in this block
        while (lo < hi) { int mid = lo + hi >>> 1; if (docs[mid] < target) lo = mid + 1; else hi = mid; }
        index = lo;
        return doc = docs[index];
    }

    /** First block, from {@code from} on, whose last page is at least the target: big steps first, then a binary search inside the last step. */
    private int findBlock(int from, int target) {
        int step = 1, lo = from, hi = from;
        while (hi < blocks && skip(hi, 0) < target) { lo = hi + 1; hi += step; step <<= 1; }
        hi = Math.min(hi, blocks);
        while (lo < hi) { int mid = lo + hi >>> 1; if (skip(mid, 0) < target) lo = mid + 1; else hi = mid; }
        return lo;
    }

    private void unpack(int b) {
        int at = postings + skip(b, 1), previous = b == 0 ? -1 : skip(b - 1, 0);
        size = Math.min(BitPacking.BLOCK, df - b * BitPacking.BLOCK);
        if (size == BitPacking.BLOCK) {
            int g = in.get(at), f = in.get(at + 1);
            BitPacking.unpack(in, at + 2, g, docs);
            BitPacking.unpack(in, at + 2 + BitPacking.bytes(g), f, freqs);
        } else {
            for (int i = 0; i < size; i++) {
                int v = 0, s = 0, x;
                do { x = in.get(at++); v |= (x & 0x7f) << s; s += 7; } while (x < 0);
                docs[i] = v;
                v = 0; s = 0;
                do { x = in.get(at++); v |= (x & 0x7f) << s; s += 7; } while (x < 0);
                freqs[i] = v;
            }
        }
        for (int i = 0; i < size; i++) previous = docs[i] = previous + docs[i] + 1;
        block = b;
        index = 0;
        positionIndex = 0;
        positionAt = positions + skip(b, 2);
        unpacked++;
    }

    // ---------- bounds, read without unpacking ----------

    /** Points the bound methods at the block that would hold {@code target}. Returns false when the list ends before it. */
    public boolean lookAt(int target) {
        if (boundBlock < block) boundBlock = block;
        if (boundBlock < blocks && skip(boundBlock, 0) < target) boundBlock = findBlock(boundBlock + 1, target);
        return boundBlock < blocks;
    }

    public int boundLastDoc() { return skip(boundBlock, 0); }
    public int boundMaxTf() { return skip(boundBlock, 3); }
    public int boundMinLength() { return skip(boundBlock, 4); }

    public int blocks() { return blocks; }
    public int maxTf(int b) { return skip(b, 3); }
    public int minLength(int b) { return skip(b, 4); }

    // ---------- positions ----------

    private int varint() {
        int v = 0, s = 0, x;
        do { x = in.get(positionAt++); v |= (x & 0x7f) << s; s += 7; } while (x < 0);
        return v;
    }

    private int openPositions = -1, openCount, openBlock = -1;

    /** How many positions the current page has. Positions of earlier pages in the block are stepped over only now, when somebody asks. */
    public int positionCount() {
        if (openPositions == index && openBlock == block) return openCount;
        while (positionIndex < index) {
            int n = openPositions == positionIndex && openBlock == block ? openCount : varint();    // the count may have been read already
            while (n-- > 0) while (in.get(positionAt++) < 0) { }
            positionIndex++;
        }
        openPositions = index;
        openBlock = block;
        return openCount = varint();
    }

    /** Fills {@code out} with the positions of the current page and returns how many. May be called once for each page. */
    public int positions(int[] out) {
        int n = positionCount(), p = 0;
        for (int i = 0; i < n; i++) out[i] = p += varint();
        positionIndex = index + 1;
        return n;
    }
}
