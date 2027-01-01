package com.jkbootup.search.bench;

import com.jkbootup.search.core.index.PageDoc;
import com.jkbootup.search.core.index.Pages;
import com.jkbootup.search.core.index.ShardIndex;
import com.jkbootup.search.core.index.Snapshot;
import com.jkbootup.search.core.query.CollectionStats;
import com.jkbootup.search.core.query.Query;
import com.jkbootup.search.core.query.QueryParser;
import com.jkbootup.search.core.query.QueryParser.Mode;
import com.jkbootup.search.core.query.SearchResult;
import com.jkbootup.search.core.query.ShardSearcher;
import com.jkbootup.search.core.spell.SpellChecker;
import com.jkbootup.search.core.text.Analyzer;
import com.jkbootup.search.core.text.Token;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Measures one index in one thread. No framework: each query runs 20 times after a warm-up and its best time counts.
 * Other programs on the computer can only make a run slower, never faster, so the best of many is the time of the code itself. p50 and p99 compare queries.
 */
public final class IndexBench {
    private interface Work { void run(String q) throws Exception; }

    public static void main(String[] args) throws Exception {
        int n = Integer.parseInt(args[0]);
        List<PageDoc> docs = Pages.generated(n);
        long text = docs.stream().mapToLong(d -> d.title().length() + d.body().length() + d.url().length()).sum();
        Pages.index(docs.subList(0, Math.min(n, 5000)), 1000);    // warm-up

        long t = System.nanoTime();
        ShardIndex index = Pages.index(docs, 2000);
        double build = seconds(t);
        int before = index.snapshot().parts().size();
        t = System.nanoTime();
        int merges = 0;
        while (index.mergeOnce()) merges++;
        double merge = seconds(t);
        ShardIndex single = Pages.index(docs, n);
        t = System.nanoTime();
        LuceneSide lucene = new LuceneSide(docs);
        double luceneBuild = seconds(t);

        Snapshot s = single.snapshot();
        long postings = 0;
        for (int i = 0; i < s.parts().getFirst().segment().termCount(); i++) postings += s.parts().getFirst().segment().df(i);
        System.out.printf("pages %,d, text %.1f MB, words %,d, postings %,d, average length %.0f words%n", n, text / 1e6, s.parts().getFirst().segment().termCount(), postings, (double) s.totalLength() / s.pages());
        System.out.printf("indexing: ours %.2f s (%,.0f pages/s), %d segments, then %d merges in %.2f s to %d segments; Lucene %.2f s with its merge to one segment%n", build, n / build, before, merges, merge, index.snapshot().parts().size(), luceneBuild);
        System.out.printf("size: ours %.1f MB, Lucene %.1f MB (both with stored text)%n", s.bytes() / 1e6, lucene.bytes() / 1e6);
        t = System.nanoTime();
        single.setPriors(Pages.priors(n));
        System.out.printf("PageRank and loading the ranks: %.2f s%n%n", seconds(t));
        Snapshot ranked = single.snapshot();

        List<String> mixed = new ArrayList<>(), rare = new ArrayList<>();
        SplittableRandom r = new SplittableRandom(4);
        for (int i = 0; i < 300; i++) {
            List<Token> w = Analyzer.analyze(docs.get(r.nextInt(n)).body());
            StringBuilder q = new StringBuilder();
            for (int k = 0; k < 3; k++) q.append(w.get(r.nextInt(w.size())).term()).append(' ');
            mixed.add(q.toString());
            rare.add(w.get(r.nextInt(w.size())).term() + " " + w.get(r.nextInt(w.size())).term());
        }
        System.out.printf("%-44s %9s %9s %9s %12s%n", "one thread, microseconds", "p50", "p95", "p99", "pages scored");
        for (boolean ranks : new boolean[] {false, true}) {
            Snapshot use = ranks ? ranked : s;
            String with = ranks ? ", words + links" : ", words";
            for (boolean pruning : new boolean[] {false, true}) measure("any of 3 words" + with + (pruning ? ", pruned" : ", every page"), mixed, q -> scored += ours(use, q, Mode.ANY, pruning).scored());
        }
        measure("any of 3 words, Lucene", mixed, q -> lucene.any(terms(q), 10));
        measure("all of 2 words", rare, q -> scored += ours(ranked, q, Mode.ALL, true).scored());
        measure("all of 2 words, Lucene", rare, q -> lucene.all(terms(q), 10));
        measure("phrase of 2 words", phrases(docs, r), q -> scored += ours(ranked, q, Mode.ALL, true).scored());
        measure("spelling: a word with two mistakes", List.of("telescpeo", "lantrrn", "volcaon", "bycicel", "glacyer"), q -> SpellChecker.suggest(ranked, q, 5));

        List<ShardIndex> halves = List.of(half(docs, 0), half(docs, 1));
        int same = 0, places = 0;
        double best = 0, got = 0;
        for (String q : mixed) {                                  // two shards with their own counts against one index with the true ones
            List<Long> whole = ours(s, q, Mode.ANY, true).hits().stream().map(h -> h.pageId()).toList();
            places += whole.size();
            List<Long> joined = joined(halves, q);
            same += (int) whole.stream().filter(joined::contains).count();
            java.util.Map<Long, Double> truth = new java.util.HashMap<>();
            Query parsed = QueryParser.parse(q, Mode.ANY);
            new ShardSearcher(s).search(parsed, 1000, CollectionStats.of(s, parsed.scored()), () -> false).hits().forEach(h -> truth.put(h.pageId(), h.score()));
            for (long id : whole) best += truth.get(id);
            for (long id : joined) got += truth.getOrDefault(id, 0.0);
        }
        System.out.printf("%ntop 10 of two shards that count for themselves: %.1f%% the same pages as with global counts; by the true scores they are worth %.2f%% of the best ten%n", 100.0 * same / places, 100 * got / best);
        lucene.close();
    }

    private static final int ROUNDS = 20;
    private static long scored;

    private static ShardIndex half(List<PageDoc> docs, int shard) { return Pages.index(docs.stream().filter(d -> PageDoc.shardOf(d.pageId(), 2) == shard).toList(), docs.size()); }

    private static List<Long> joined(List<ShardIndex> halves, String q) {
        return halves.stream().flatMap(h -> ours(h.snapshot(), q, Mode.ANY, true).hits().stream()).sorted(com.jkbootup.search.core.query.Hit.BEST_FIRST).limit(10).map(h -> h.pageId()).toList();
    }

    private static SearchResult ours(Snapshot s, String text, Mode mode, boolean pruning) {
        Query q = QueryParser.parse(text, mode);
        return new ShardSearcher(s, pruning).search(q, 10, CollectionStats.of(s, q.scored()), () -> false);
    }

    private static List<String> terms(String q) { return Analyzer.analyze(q).stream().map(Token::term).toList(); }

    private static List<String> phrases(List<PageDoc> docs, SplittableRandom r) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 300; i++) { List<Token> w = Analyzer.analyze(docs.get(r.nextInt(docs.size())).body()); int at = r.nextInt(w.size() - 1); out.add('"' + w.get(at).term() + " " + w.get(at + 1).term() + '"'); }
        return out;
    }

    private static void measure(String name, List<String> queries, Work work) throws Exception {
        long end = System.nanoTime() + 1_500_000_000L;
        while (System.nanoTime() < end) for (String q : queries) work.run(q);
        scored = 0;
        double[] times = new double[queries.size()];
        Arrays.fill(times, Double.MAX_VALUE);
        for (int round = 0; round < ROUNDS; round++)
            for (int i = 0; i < times.length; i++) { long t = System.nanoTime(); work.run(queries.get(i)); times[i] = Math.min(times[i], (System.nanoTime() - t) / 1000.0); }
        Arrays.sort(times);
        System.out.printf("%-44s %9.0f %9.0f %9.0f %12s%n", name, times[times.length / 2], times[(int) (times.length * 0.95)], times[(int) (times.length * 0.99)], scored == 0 ? "" : String.format("%,d", scored / times.length / ROUNDS));
    }

    private static double seconds(long since) { return (System.nanoTime() - since) / 1e9; }
}
