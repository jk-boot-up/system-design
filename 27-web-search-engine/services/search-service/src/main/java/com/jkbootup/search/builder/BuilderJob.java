package com.jkbootup.search.builder;

import com.jkbootup.search.SearchProperties;
import com.jkbootup.search.core.corpus.CorpusGenerator;
import com.jkbootup.search.core.index.PageDoc;
import com.jkbootup.search.core.rank.LinkGraph;
import com.jkbootup.search.core.rank.PageRank;
import com.jkbootup.search.store.PageLog;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Runs once and ends: fills an empty page log with the generated web, then computes PageRank over all links. Safe to run again at any time. */
@Component
@ConditionalOnProperty(name = "search.role", havingValue = "builder")
public class BuilderJob implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(BuilderJob.class);

    private final SearchProperties props;
    private final PageLog pages;

    public BuilderJob(SearchProperties props, PageLog pages) { this.props = props; this.pages = pages; }

    @Override public void run(ApplicationArguments args) {
        pages.createShards(props.shards());
        if (pages.countPages() == 0) fill(); else log.info("the page log has pages already; nothing generated");
        rank();
    }

    private void fill() {
        long start = System.nanoTime();
        List<List<PageLog.NewPage>> waiting = new ArrayList<>();
        for (int s = 0; s < props.shards(); s++) waiting.add(new ArrayList<>());
        List<CorpusGenerator.Page> web = CorpusGenerator.generate(props.builder().pages(), props.builder().seed());
        for (CorpusGenerator.Page p : web) {
            PageDoc doc = PageDoc.of(p.url(), p.title(), p.body(), p.crawledAt());
            int shard = PageDoc.shardOf(doc.pageId(), props.shards());
            List<PageLog.NewPage> batch = waiting.get(shard);
            batch.add(new PageLog.NewPage(doc, p.links().stream().mapToLong(PageDoc::pageId).toArray()));
            if (batch.size() == 500) { pages.putAll(shard, batch); batch.clear(); }
        }
        for (int s = 0; s < props.shards(); s++) if (!waiting.get(s).isEmpty()) pages.putAll(s, waiting.get(s));
        log.info("wrote {} pages in {} ms", web.size(), (System.nanoTime() - start) / 1_000_000);
    }

    void rank() {
        long start = System.nanoTime();
        PageLog.Links links = pages.links();
        LinkGraph graph = LinkGraph.of(links.ids(), links.links());
        PageRank.Result r = graph.rank(1e-8, 100);
        double[] relative = r.rank().clone();
        for (int i = 0; i < relative.length; i++) relative[i] *= relative.length;
        long version = pages.saveRanks(graph.ids(), relative, graph.links(), r.rounds(), props.shards());
        log.info("ranked {} pages over {} links in {} rounds, version {}, {} ms", relative.length, graph.links(), r.rounds(), version, (System.nanoTime() - start) / 1_000_000);
    }
}
