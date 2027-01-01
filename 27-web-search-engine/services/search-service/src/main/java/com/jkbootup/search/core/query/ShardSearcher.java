package com.jkbootup.search.core.query;

import com.jkbootup.search.core.index.PostingsCursor;
import com.jkbootup.search.core.index.Segment;
import com.jkbootup.search.core.index.Snapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Finds the best pages of one snapshot. Two ways through the postings:
 *
 * <ul>
 *   <li><b>Every word required:</b> start with the rarest word and let the others jump to its pages. The cost follows the rarest word.</li>
 *   <li><b>Any word:</b> block-max pruning. For each block of 128 pages the index knows the largest score it can give. When even the sum of these limits
 *       does not reach the current bar, the blocks are skipped without unpacking them. The result is exactly the same as without skipping.</li>
 * </ul>
 */
public final class ShardSearcher {
    /** Limits and scores are the same formula in a different order of additions. This covers the rounding, so no page is lost by it. */
    private static final double SLACK = 1e-9;
    private static final int CHECK_EVERY = 256;

    private final Snapshot snapshot;
    private final boolean pruning;

    public ShardSearcher(Snapshot snapshot) { this(snapshot, true); }

    /** {@code pruning = false} scores every page that has any of the words; it is the reference for tests and for the benchmark. */
    public ShardSearcher(Snapshot snapshot, boolean pruning) { this.snapshot = snapshot; this.pruning = pruning; }

    public SearchResult search(Query q, int k, CollectionStats stats, BooleanSupplier outOfTime) {
        Run run = new Run(q, k, stats, outOfTime);
        for (Snapshot.Part part : snapshot.parts()) {
            if (run.stopped) break;
            run.part(part);
        }
        return new SearchResult(run.top.best(), run.matched, run.exact, !run.stopped, run.scored, run.blocks);
    }

    /** A word of the query inside one segment. */
    private static final class Scorer {
        final PostingsCursor cursor;
        final double idf, limit;
        private final Bm25 bm25;
        private int limitEnd = -1;                                // last page for which blockLimit holds
        private double blockLimit;

        Scorer(PostingsCursor c, double idf, Bm25 bm25) {
            this.cursor = c;
            this.idf = idf;
            this.bm25 = bm25;
            double m = 0;
            for (int b = 0; b < c.blocks(); b++) m = Math.max(m, bm25.score(idf, c.maxTf(b), c.minLength(b)));
            this.limit = m;
        }

        /** The most that this word can give to the page and its neighbours up to {@link #limitEnd}. Computed once for each block, not for each page. */
        double limitAt(int doc) {
            if (doc > limitEnd) {
                if (cursor.lookAt(doc)) {
                    blockLimit = bm25.score(idf, cursor.boundMaxTf(), cursor.boundMinLength());
                    limitEnd = cursor.boundLastDoc();
                } else {
                    blockLimit = 0;
                    limitEnd = PostingsCursor.END - 1;
                }
            }
            return blockLimit;
        }
    }

    private final class Run {
        final Query q;
        final CollectionStats stats;
        final Bm25 bm25;
        final TopK top;
        final BooleanSupplier outOfTime;
        long matched, scored, blocks;
        boolean exact = true, stopped;
        int sinceCheck;

        Run(Query q, int k, CollectionStats stats, BooleanSupplier outOfTime) {
            this.q = q; this.stats = stats; this.outOfTime = outOfTime;
            this.bm25 = new Bm25(stats.averageLength());
            this.top = new TopK(k);
        }

        Scorer scorer(Segment s, String term) {
            int t = s.find(term);
            return t < 0 ? null : new Scorer(s.cursor(t), Bm25.idf(stats.pages(), Math.max(1, stats.df().getOrDefault(term, 0L))), bm25);
        }

        boolean timeUp() {
            if (++sinceCheck < CHECK_EVERY) return false;
            sinceCheck = 0;
            return stopped = outOfTime.getAsBoolean();
        }

        void part(Snapshot.Part part) {
            Segment s = part.segment();
            List<Scorer> must = new ArrayList<>(), should = new ArrayList<>();
            for (String t : q.must()) { Scorer c = scorer(s, t); if (c == null) return; must.add(c); }
            for (String t : q.should()) { Scorer c = scorer(s, t); if (c != null) should.add(c); }
            PostingsCursor site = null;
            if (q.site() != null) { int t = s.find("site:" + q.site()); if (t < 0) return; site = s.cursor(t); }
            List<PostingsCursor> not = new ArrayList<>();
            for (String w : q.not()) { int t = s.find(w); if (t >= 0) not.add(s.cursor(t)); }

            if (must.isEmpty() && site == null) any(part, should, not); else all(part, must, should, site, not);
            for (Scorer c : must) blocks += c.cursor.unpacked();
            for (Scorer c : should) blocks += c.cursor.unpacked();
        }

        // ---------- every word required ----------

        void all(Snapshot.Part part, List<Scorer> must, List<Scorer> should, PostingsCursor site, List<PostingsCursor> not) {
            List<PostingsCursor> required = new ArrayList<>();
            for (Scorer m : must) required.add(m.cursor);
            if (site != null) required.add(site);
            required.sort(java.util.Comparator.comparingInt(PostingsCursor::df));
            List<PhraseMatcher> phrases = q.phrases().stream().map(p -> new PhraseMatcher(part.segment(), p)).toList();
            boolean needsAny = must.isEmpty();                    // only the site is required: a page must still have one of the words
            PostingsCursor lead = required.getFirst();
            int doc = lead.next();
            search:
            while (doc != PostingsCursor.END) {
                if (timeUp()) return;
                for (int i = 1; i < required.size(); i++) {
                    int at = required.get(i).advance(doc);
                    if (at > doc) { doc = at == PostingsCursor.END ? at : lead.advance(at); continue search; }
                }
                if (accepted(part, doc, not) && phrasesMatch(phrases, doc)) {
                    double text = 0;
                    boolean found = !needsAny;
                    for (Scorer m : must) text += bm25.score(m.idf, m.cursor.tf(), part.segment().length(doc));
                    for (Scorer c : should)
                        if (c.cursor.advance(doc) == doc) { text += bm25.score(c.idf, c.cursor.tf(), part.segment().length(doc)); found = true; }
                    if (found) offer(part, doc, text);
                }
                doc = lead.next();
            }
        }

        private static boolean phrasesMatch(List<PhraseMatcher> phrases, int doc) {
            for (PhraseMatcher p : phrases) if (!p.matches(doc)) return false;
            return true;
        }

        // ---------- any word ----------

        void any(Snapshot.Part part, List<Scorer> list, List<PostingsCursor> not) {
            Scorer[] c = list.toArray(Scorer[]::new), byLimit = c.clone();
            java.util.Arrays.sort(byLimit, java.util.Comparator.comparingDouble((Scorer s) -> s.limit).reversed());
            for (Scorer s : c) s.cursor.next();
            while (true) {
                if (timeUp()) return;
                sort(c);
                double bar = pruning ? top.bar() - SLACK : Double.NEGATIVE_INFINITY;

                // The pivot: the first word at which the limits so far, plus the best possible fame, reach the bar. No page before it can win.
                double limit = part.maxPrior();
                int pivot = -1;
                for (int i = 0; i < c.length; i++) {
                    if (c[i].cursor.doc() == PostingsCursor.END) break;
                    limit += c[i].limit;
                    if (limit >= bar) { pivot = i; break; }
                }
                if (pivot < 0) { if (c.length > 0 && c[0].cursor.doc() != PostingsCursor.END) exact = false; return; }
                int doc = c[pivot].cursor.doc();
                if (pruning && bar > Double.NEGATIVE_INFINITY) {
                    while (pivot + 1 < c.length && c[pivot + 1].cursor.doc() == doc) pivot++;
                    // The same question with the sharper limits of the blocks that hold this page, still without unpacking anything.
                    double blockLimit = 0;
                    int blockEnd = PostingsCursor.END - 1;
                    for (int i = 0; i <= pivot; i++) {
                        blockLimit += c[i].limitAt(doc);
                        blockEnd = Math.min(blockEnd, c[i].limitEnd);
                    }
                    if (blockLimit + part.maxPrior() < bar) {     // nothing in these blocks can win: go behind the nearest block end
                        int to = blockEnd + 1;
                        if (pivot + 1 < c.length) to = Math.min(to, c[pivot + 1].cursor.doc());
                        jump(c, pivot, Math.max(to, doc + 1));
                        continue;
                    }
                    // Now the real scores, the most important word first. Each one replaces its limit, and as soon as the rest cannot reach the bar any more
                    // the page is dropped. That is how a word like "the" stays unread: it is asked last, and it hardly ever gets its turn.
                    double possible = blockLimit + part.priors()[doc];
                    for (int i = 0; possible >= bar && i < byLimit.length; i++) {
                        Scorer w = byLimit[i];
                        if (w.cursor.doc() > doc) continue;       // this word is behind the page already, it was not counted
                        possible += (w.cursor.advance(doc) == doc ? bm25.score(w.idf, w.cursor.tf(), part.segment().length(doc)) : 0) - w.limitAt(doc);
                    }
                    if (possible < bar) {
                        exact = false;
                        for (int i = 0; i <= pivot; i++) if (c[i].cursor.doc() == doc) c[i].cursor.next();
                        continue;
                    }
                }
                double text = 0;
                // Added in the order of the query, not of the sorted cursors: a + b + c and c + b + a differ in the last digit, and then two copies of a
                // shard would order equal pages differently.
                for (Scorer s : list) if (s.cursor.doc() == doc) text += bm25.score(s.idf, s.cursor.tf(), part.segment().length(doc));
                if (accepted(part, doc, not)) offer(part, doc, text);
                for (Scorer s : c) if (s.cursor.doc() == doc) s.cursor.next();
            }
        }

        void jump(Scorer[] c, int upTo, int target) {
            exact = false;
            for (int i = 0; i <= upTo; i++) c[i].cursor.advance(target);
        }

        // ---------- shared ----------

        boolean accepted(Snapshot.Part part, int doc, List<PostingsCursor> not) {
            if (part.isDead(doc)) return false;
            for (PostingsCursor n : not) if (n.advance(doc) == doc) return false;
            return true;
        }

        void offer(Snapshot.Part part, int doc, double text) {
            matched++;
            scored++;
            double prior = part.priors()[doc];
            if (text + prior >= top.bar()) top.offer(new Hit(part.segment().pageId(doc), text + prior, text, prior, part.segment().fingerprint(doc)));
        }
    }

    /** A handful of cursors that are almost sorted already: insertion sort is the right tool. */
    private static void sort(Scorer[] c) {
        for (int i = 1; i < c.length; i++) {
            Scorer x = c[i];
            int j = i - 1;
            while (j >= 0 && c[j].cursor.doc() > x.cursor.doc()) { c[j + 1] = c[j]; j--; }
            c[j + 1] = x;
        }
    }

    /** Checks that words stand next to each other. Has its own cursors, because a phrase may contain the same word twice. */
    private static final class PhraseMatcher {
        private final PostingsCursor[] cursors;
        private int[][] positions;

        PhraseMatcher(Segment s, List<String> terms) {
            cursors = terms.stream().map(t -> s.cursor(s.find(t))).toArray(PostingsCursor[]::new);
            positions = new int[cursors.length][16];
        }

        boolean matches(int doc) {
            int[] counts = new int[cursors.length];
            for (int i = 0; i < cursors.length; i++) {
                if (cursors[i].advance(doc) != doc) return false;
                int n = cursors[i].positionCount();
                if (n > positions[i].length) positions[i] = new int[n * 2];
                counts[i] = cursors[i].positions(positions[i]);
            }
            // For each place of the leading word: does word i stand i places later? One pointer per word, each moves only forward.
            int[] at = new int[cursors.length];
            starts:
            for (int a = 0; a < counts[0]; a++) {
                int start = positions[0][a];
                for (int i = 1; i < cursors.length; i++) {
                    while (at[i] < counts[i] && positions[i][at[i]] < start + i) at[i]++;
                    if (at[i] == counts[i]) return false;
                    if (positions[i][at[i]] != start + i) continue starts;
                }
                return true;
            }
            return false;
        }
    }
}
