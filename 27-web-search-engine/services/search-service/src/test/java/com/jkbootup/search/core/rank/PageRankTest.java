package com.jkbootup.search.core.rank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.jkbootup.search.core.corpus.CorpusGenerator;
import com.jkbootup.search.core.index.PageDoc;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class PageRankTest {
    @Test void aRingIsEqualForAll() {
        PageRank.Result r = LinkGraph.of(new long[] {10, 20, 30}, new long[][] {{20}, {30}, {10}}).rank(1e-12, 200);
        assertThat(r.rank()).containsExactly(new double[] {1 / 3.0, 1 / 3.0, 1 / 3.0}, within(1e-9));
    }

    /** a and b link to c, c links nowhere. By hand: a = b = x, c = x + 0.85·2x, and all add up to 1, so x = 1 / 4.7. */
    @Test void agreesWithACalculationByHand() {
        double[] r = LinkGraph.of(new long[] {1, 2, 3}, new long[][] {{3}, {3}, {}}).rank(1e-13, 500).rank();
        double x = 1 / 4.7;
        assertThat(r).containsExactly(new double[] {x, x, 2.7 * x}, within(1e-9));
    }

    @Test void nothingIsLostOnPagesWithoutLinks() {
        double[] r = LinkGraph.of(new long[] {1, 2, 3, 4}, new long[][] {{2}, {}, {}, {1, 2}}).rank(1e-10, 200).rank();
        assertThat(Arrays.stream(r).sum()).isCloseTo(1, within(1e-9));
    }

    @Test void linksToItselfTwiceOrToNowhereDoNotCount() {
        LinkGraph g = LinkGraph.of(new long[] {5, 1}, new long[][] {{5, 1, 1, 99}, {}});
        assertThat(g.links()).isEqualTo(1);
        assertThat(g.ids()).containsExactly(1, 5);
    }

    @Test void homePagesBecomeFamousAndSpamDoesNot() {
        var web = CorpusGenerator.generate(4000, CorpusGenerator.SEED);
        LinkGraph g = LinkGraph.of(web.stream().mapToLong(p -> PageDoc.pageId(p.url())).toArray(), web.stream().map(p -> p.links().stream().mapToLong(PageDoc::pageId).toArray()).toArray(long[][]::new));
        PageRank.Result r = g.rank(1e-8, 100);
        assertThat(r.lastChange()).isLessThan(1e-8);
        java.util.function.Predicate<String> home = u -> u.chars().filter(c -> c == '/').count() == 3 && u.endsWith("/"), spam = u -> u.startsWith("https://best-");
        assertThat(average(web, g, r, home)).isGreaterThan(20 * average(web, g, r, spam));
    }

    private static double average(java.util.List<CorpusGenerator.Page> web, LinkGraph g, PageRank.Result r, java.util.function.Predicate<String> which) {
        return web.stream().filter(p -> which.test(p.url())).mapToDouble(p -> r.rank()[Arrays.binarySearch(g.ids(), PageDoc.pageId(p.url()))]).average().orElseThrow();
    }

    @Test void theGeneratedWebIsTheSameEveryTime() {
        assertThat(CorpusGenerator.generate(800, 7)).isEqualTo(CorpusGenerator.generate(800, 7)).isNotEqualTo(CorpusGenerator.generate(800, 8));
    }
}
