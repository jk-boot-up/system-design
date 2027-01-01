package com.jkbootup.search.core.index;

import java.util.List;

/**
 * Everything one search needs, fixed at one moment. A search takes the snapshot once and never looks at the index again, so refreshes, deletes and
 * merges that finish meanwhile cannot disturb it.
 */
public record Snapshot(List<Part> parts, long sequence) {

    public record Part(Segment segment, long[] dead, float[] priors, float maxPrior) {
        static Part of(Segment s, long[] dead, PriorTable table) {
            float[] p = new float[s.pageCount()];
            float max = 0;
            for (int d = 0; d < p.length; d++) { p[d] = table.get(s.pageId(d)); max = Math.max(max, p[d]); }
            return new Part(s, dead, p, max);
        }

        Part withDead(int doc) { return new Part(segment, Bits.with(dead, doc, segment.pageCount()), priors, maxPrior); }

        public boolean isDead(int doc) { return Bits.get(dead, doc); }
        public int deadCount() { return Bits.count(dead); }
        public int livePages() { return segment.pageCount() - deadCount(); }
    }

    public int livePages() { return parts.stream().mapToInt(Part::livePages).sum(); }
    public int deadPages() { return parts.stream().mapToInt(Part::deadCount).sum(); }

    /** Counts still include deleted pages until a merge removes them. That is why two copies of a shard can give slightly different scores. */
    public long pages() { return parts.stream().mapToLong(p -> p.segment().pageCount()).sum(); }
    public long totalLength() { return parts.stream().mapToLong(p -> p.segment().totalLength()).sum(); }

    public long df(String term) {
        long n = 0;
        for (Part p : parts) { int t = p.segment().find(term); if (t >= 0) n += p.segment().df(t); }
        return n;
    }

    public long bytes() { return parts.stream().mapToLong(p -> p.segment().sizeInBytes()).sum(); }
}
