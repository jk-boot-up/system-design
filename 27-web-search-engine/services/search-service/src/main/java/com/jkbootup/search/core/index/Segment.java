package com.jkbootup.search.core.index;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * A finished piece of the index. It never changes, so any number of threads read it without a lock, and the operating system may keep it in its
 * page cache. The dictionary and the small per-page numbers are unpacked into memory; postings, positions and texts stay in the buffer.
 */
public final class Segment {
    private final ByteBuffer in;
    private final int pageCount, postingsAt, skipsAt, positionsAt, storedAt;
    private final String[] terms;
    private final int[] df, postings, skips, positions;
    private final long[] pageIds, fingerprints;
    private final int[] lengths, storedOffsets;
    private final long totalLength;

    public Segment(ByteBuffer in) {
        this.in = in;
        if (in.limit() < SegmentWriter.HEADER + 4 || in.getInt(0) != SegmentWriter.MAGIC) throw new CorruptIndexException("not a segment");
        if (in.getInt(4) != SegmentWriter.VERSION) throw new CorruptIndexException("unknown segment version " + in.getInt(4));
        pageCount = in.getInt(8);
        int termCount = in.getInt(12);
        postingsAt = in.getInt(16); skipsAt = in.getInt(20); positionsAt = in.getInt(24);
        storedAt = in.getInt(36);

        terms = new String[termCount];
        df = new int[termCount]; postings = new int[termCount]; skips = new int[termCount]; positions = new int[termCount];
        ByteBuffer d = in.duplicate();
        d.position(in.getInt(28));
        String before = "";
        for (int t = 0; t < termCount; t++) {
            int shared = varint(d);
            terms[t] = before = before.substring(0, shared) + text(d);
            df[t] = varint(d);
            postings[t] = d.getInt(); skips[t] = d.getInt(); positions[t] = d.getInt();
        }
        pageIds = new long[pageCount]; fingerprints = new long[pageCount]; lengths = new int[pageCount]; storedOffsets = new int[pageCount];
        d.position(in.getInt(32));
        long sum = 0;
        for (int p = 0; p < pageCount; p++) {
            pageIds[p] = d.getLong(); lengths[p] = d.getInt(); fingerprints[p] = d.getLong(); storedOffsets[p] = d.getInt();
            sum += lengths[p];
        }
        totalLength = sum;
    }

    /** Reads every byte once. Done when a file is opened, not for each search. */
    void verify() {
        CRC32 crc = new CRC32();
        ByteBuffer all = in.duplicate();
        all.position(0).limit(in.limit() - 4);
        crc.update(all);
        if ((int) crc.getValue() != in.getInt(in.limit() - 4)) throw new CorruptIndexException("checksum does not match");
    }

    public int pageCount() { return pageCount; }
    public int termCount() { return terms.length; }
    public long totalLength() { return totalLength; }
    public int sizeInBytes() { return in.limit(); }
    public long pageId(int doc) { return pageIds[doc]; }
    public int length(int doc) { return lengths[doc]; }
    public long fingerprint(int doc) { return fingerprints[doc]; }
    public String term(int t) { return terms[t]; }
    public int df(int t) { return df[t]; }

    /** Number of the term, or negative. */
    public int find(String term) { return Arrays.binarySearch(terms, term); }

    public PostingsCursor cursor(int t) {
        return new PostingsCursor(in, postingsAt + postings[t], skipsAt + skips[t], positionsAt + positions[t], df[t]);
    }

    ByteBuffer bytes() { return in.duplicate().position(0); }

    byte[] storedBytes(int doc) {
        int at = storedAt + storedOffsets[doc], n = in.getInt(at + 4) + 8;
        byte[] b = new byte[n];
        in.get(at, b);
        return b;
    }

    public PageDoc page(int doc) {
        ByteBuffer packed = ByteBuffer.wrap(storedBytes(doc));
        byte[] raw = new byte[packed.getInt()];
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(packed.array(), 8, packed.getInt());
            if (inflater.inflate(raw) != raw.length) throw new CorruptIndexException("stored page is cut off");
        } catch (DataFormatException e) {
            throw new CorruptIndexException("stored page: " + e.getMessage());
        } finally {
            inflater.end();
        }
        ByteBuffer r = ByteBuffer.wrap(raw);
        long crawledAt = r.getLong();
        String url = text(r), site = text(r), title = text(r), body = text(r);
        return new PageDoc(pageIds[doc], url, site, title, body, crawledAt);
    }

    private static int varint(ByteBuffer b) {
        int v = 0, s = 0, x;
        do { x = b.get(); v |= (x & 0x7f) << s; s += 7; } while (x < 0);
        return v;
    }

    private static String text(ByteBuffer b) {
        byte[] t = new byte[varint(b)];
        b.get(t);
        return new String(t, StandardCharsets.UTF_8);
    }
}
