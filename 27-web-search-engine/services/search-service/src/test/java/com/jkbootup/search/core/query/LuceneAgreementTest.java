package com.jkbootup.search.core.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.jkbootup.search.bench.LuceneSide;
import com.jkbootup.search.core.index.PageDoc;
import com.jkbootup.search.core.index.Pages;
import com.jkbootup.search.core.index.ShardIndex;
import com.jkbootup.search.core.query.QueryParser.Mode;
import com.jkbootup.search.core.text.Analyzer;
import com.jkbootup.search.core.text.Token;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** An independent judge: Lucene gets the same words and must come to the same scores. */
class LuceneAgreementTest {
    /** Lucene keeps page lengths in one byte, exact only up to 40. With pages cut to 38 words both sides compute with the same lengths. */
    @Test void scoresAreEqualToLucene() throws Exception {
        List<PageDoc> docs = Pages.generated(3000).stream().map(d -> PageDoc.of(d.url(), "", Analyzer.analyze(d.body()).stream().limit(38).map(Token::term).collect(Collectors.joining(" ")), 1)).toList();
        ShardIndex ours = Pages.index(docs, 3000);
        try (LuceneSide lucene = new LuceneSide(docs)) {
            for (String q : List.of("lantern", "the lantern wick", "coffee roast crema", "in the village", "mirror star the", "compass sail mast bake")) {
                List<Hit> mine = ShardSearcherTest.search(ours, q, Mode.ANY, 20, true).hits();
                List<LuceneSide.Scored> theirs = lucene.any(Analyzer.analyze(q).stream().map(Token::term).toList(), 20);
                assertThat(mine).as(q).hasSameSizeAs(theirs);
                for (int i = 0; i < mine.size(); i++) assertThat(mine.get(i).score()).as(q + " place " + i).isCloseTo(theirs.get(i).score(), within(1e-4));
                Map<Long, Double> byPage = theirs.stream().collect(Collectors.toMap(LuceneSide.Scored::pageId, LuceneSide.Scored::score));
                double last = theirs.getLast().score();
                for (Hit h : mine) if (h.score() > last + 1e-4) assertThat(byPage).containsKey(h.pageId());
            }
        }
    }
}
