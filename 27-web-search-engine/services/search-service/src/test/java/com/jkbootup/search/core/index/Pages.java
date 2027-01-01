package com.jkbootup.search.core.index;

import com.jkbootup.search.core.corpus.CorpusGenerator;
import com.jkbootup.search.core.rank.LinkGraph;
import com.jkbootup.search.core.rank.PageRank;
import java.util.List;

/** Pages for tests, all from the generator with its fixed seed. */
public final class Pages {
    private Pages() { }

    public static List<PageDoc> generated(int n) { return CorpusGenerator.generate(n, CorpusGenerator.SEED).stream().map(p -> PageDoc.of(p.url(), p.title(), p.body(), p.crawledAt())).toList(); }

    public static PageDoc page(String name, String body) { return PageDoc.of("https://test.test/" + name, "", body, 1); }

    public static ShardIndex index(List<PageDoc> docs, int perSegment) {
        ShardIndex index = ShardIndex.inMemory();
        long seq = 0;
        for (PageDoc d : docs) { index.put(d, ++seq); if (seq % perSegment == 0) index.refresh(); }
        index.refresh();
        return index;
    }

    public static PriorTable priors(int n) {
        List<CorpusGenerator.Page> web = CorpusGenerator.generate(n, CorpusGenerator.SEED);
        LinkGraph g = LinkGraph.of(web.stream().mapToLong(p -> PageDoc.pageId(p.url())).toArray(), web.stream().map(p -> p.links().stream().mapToLong(PageDoc::pageId).toArray()).toArray(long[][]::new));
        PageRank.Result r = g.rank(1e-8, 100);
        double[] relative = r.rank().clone();
        for (int i = 0; i < relative.length; i++) relative[i] *= relative.length;
        return PriorTable.of(g.ids(), relative, 1);
    }
}
