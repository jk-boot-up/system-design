package com.jkbootup.search.bench;

import com.jkbootup.search.core.index.PageDoc;
import com.jkbootup.search.core.index.Pages;
import com.jkbootup.search.core.index.PostingsCursor;
import com.jkbootup.search.core.index.PriorTable;
import com.jkbootup.search.core.index.Segment;
import com.jkbootup.search.core.index.SegmentWriter;
import com.jkbootup.search.core.index.ShardIndex;
import com.jkbootup.search.core.index.Snapshot;
import com.jkbootup.search.core.query.Bm25;
import com.jkbootup.search.core.query.CollectionStats;
import com.jkbootup.search.core.query.QueryParser;
import com.jkbootup.search.core.query.SearchResult;
import com.jkbootup.search.core.query.ShardSearcher;
import com.jkbootup.search.core.rank.LinkGraph;
import com.jkbootup.search.core.spell.SpellChecker;
import com.jkbootup.search.core.text.Analyzer;
import java.util.List;

/** Prints the values that the animation and the documents show, so that anybody can check them:  ./gradlew values */
public final class WalkthroughValues {
    public static void main(String[] args) {
        System.out.println("== four small pages");
        List<PageDoc> four = List.of(Pages.page("a", "The lantern needs a wick"), Pages.page("b", "A wick and clean glass"), Pages.page("c", "Lanterns, glass and lantern oil"), Pages.page("d", "The harbour crane"));
        for (PageDoc p : four) System.out.println(p.url() + "  " + Analyzer.analyze(p.body()).stream().map(t -> t.term() + "@" + t.position()).toList());
        Segment s = SegmentWriter.build(four);
        double average = (double) s.totalLength() / s.pageCount();
        System.out.println("average length " + average);
        for (String w : List.of("lantern", "wick", "glass", "the")) {
            PostingsCursor c = s.cursor(s.find(w));
            double idf = Bm25.idf(4, c.df());
            System.out.printf("%-8s df %d idf %.3f :", w, c.df(), idf);
            for (int d = c.next(); d != PostingsCursor.END; d = c.next()) System.out.printf("  page %d tf %d len %d score %.3f", d, c.tf(), s.length(d), new Bm25(average).score(idf, c.tf(), s.length(d)));
            System.out.println();
        }
        System.out.println("== one word repeated, idf 3, page of average length");
        for (int tf : new int[] {1, 2, 5, 10, 40, 1000}) System.out.printf("tf %d -> %.2f%n", tf, new Bm25(100).score(3, tf, 100));

        System.out.println("== a and b link to c");
        for (int rounds : new int[] {0, 1, 2, 3, 100}) System.out.println("after " + rounds + ": " + java.util.Arrays.stream(LinkGraph.of(new long[] {1, 2, 3}, new long[][] {{3}, {3}, {}}).rank(0, rounds).rank()).mapToObj("%.3f"::formatted).toList());
        for (double r : new double[] {0.2, 1, 5, 50, 500}) System.out.printf("relative rank %.1f gives %.2f points%n", r, PriorTable.prior(r));

        System.out.println("== shard 0 of the 20 000 generated pages");
        List<PageDoc> docs = Pages.generated(20_000).stream().filter(d -> PageDoc.shardOf(d.pageId(), 2) == 0).toList();
        ShardIndex index = Pages.index(docs, docs.size());
        index.setPriors(Pages.priors(20_000));
        Snapshot snap = index.snapshot();
        Segment big = snap.parts().getFirst().segment();
        System.out.printf("pages %d, words %d, bytes %d, average length %.1f, best prior %.3f%n", big.pageCount(), big.termCount(), big.sizeInBytes(), (double) big.totalLength() / big.pageCount(), snap.parts().getFirst().maxPrior());
        for (String w : List.of("the", "violin", "rosin", "lantern", "wick")) { PostingsCursor c = big.cursor(big.find(w)); System.out.printf("%-8s in %d pages, %d blocks, idf %.2f%n", w, c.df(), c.blocks(), Bm25.idf(big.pageCount(), c.df())); }
        for (boolean pruning : new boolean[] {false, true}) print("the violin rosin, any, pruning " + pruning, search(snap, "the violin rosin", QueryParser.Mode.ANY, pruning));
        print("lantern wick, all", search(snap, "lantern wick", QueryParser.Mode.ALL, true));
        print("\"lantern wick\"", search(snap, "\"lantern wick\"", QueryParser.Mode.ALL, true));
        PostingsCursor the = big.cursor(big.find("the"));
        the.advance(5000);
        System.out.println("'the' to page 5000: at " + the.doc() + " after unpacking " + the.unpacked() + " block; block limits: tf " + (the.lookAt(5000) ? the.boundMaxTf() : -1) + ", shortest " + the.boundMinLength() + ", last page " + the.boundLastDoc());
        System.out.println("telescpoe -> " + SpellChecker.suggest(snap, "telescpoe", 3));
        System.out.println("lantren -> " + SpellChecker.suggest(snap, "lantren", 3));
    }

    private static SearchResult search(Snapshot s, String text, QueryParser.Mode mode, boolean pruning) {
        var q = QueryParser.parse(text, mode);
        return new ShardSearcher(s, pruning).search(q, 10, CollectionStats.of(s, q.scored()), () -> false);
    }

    private static void print(String name, SearchResult r) {
        System.out.printf("%s: matched %d exact %b, scored %d, blocks %d, best %.3f (%.3f + %.3f), tenth %.3f%n", name, r.matched(), r.exact(), r.scored(), r.blocks(), r.hits().getFirst().score(), r.hits().getFirst().text(), r.hits().getFirst().prior(), r.hits().getLast().score());
    }
}
