package com.jkbootup.search.core.query;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.search.core.index.PageDoc;
import com.jkbootup.search.core.index.Pages;
import com.jkbootup.search.core.index.ShardIndex;
import com.jkbootup.search.core.index.Snapshot;
import com.jkbootup.search.core.query.QueryParser.Mode;
import com.jkbootup.search.core.text.Analyzer;
import com.jkbootup.search.core.text.Token;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ShardSearcherTest {
    private static final int N = 4000;
    private static final List<PageDoc> DOCS = Pages.generated(N);
    private static final ShardIndex INDEX = Pages.index(DOCS, 1500);
    static { INDEX.setPriors(Pages.priors(N)); }

    static SearchResult search(ShardIndex index, String text, Mode mode, int k, boolean pruning) {
        Snapshot s = index.snapshot();
        Query q = QueryParser.parse(text, mode);
        return new ShardSearcher(s, pruning).search(q, k, CollectionStats.of(s, q.scored()), () -> false);
    }

    private static String randomQuery(SplittableRandom r) {
        int words = 1 + r.nextInt(5);
        return java.util.stream.IntStream.range(0, words).mapToObj(i -> {
            List<Token> t = Analyzer.analyze(DOCS.get(r.nextInt(N)).body());
            return t.get(r.nextInt(t.size())).term();
        }).collect(Collectors.joining(" "));
    }

    @Test void skippingBlocksNeverChangesTheAnswer() {
        SplittableRandom r = new SplittableRandom(42);
        for (int i = 0; i < 500; i++) {
            String q = randomQuery(r);
            int k = 1 + r.nextInt(30);
            assertThat(search(INDEX, q, Mode.ANY, k, true).hits()).as(q).isEqualTo(search(INDEX, q, Mode.ANY, k, false).hits());
        }
    }

    @Test void skippingBlocksSavesMostOfTheWork() {
        SearchResult all = search(INDEX, "the violin rosin", Mode.ANY, 10, false), pruned = search(INDEX, "the violin rosin", Mode.ANY, 10, true);
        assertThat(all.exact()).isTrue();
        assertThat(pruned.exact()).isFalse();
        assertThat(pruned.scored()).isLessThan(all.scored() / 5);
        assertThat(pruned.blocks()).as("the blocks of 'the' stay unread").isLessThan(all.blocks());
        assertThat(pruned.matched()).isLessThanOrEqualTo(all.matched());
    }

    @Test void requiredWordsMatchALookThroughEveryPage() {
        SplittableRandom r = new SplittableRandom(9);
        for (int i = 0; i < 60; i++) {
            String q = randomQuery(r);
            List<String> want = Analyzer.analyze(q).stream().map(Token::term).toList();
            long expected = DOCS.stream().filter(d -> terms(d).containsAll(want)).count();
            SearchResult found = search(INDEX, q, Mode.ALL, 10, true);
            assertThat(found.matched()).as(q).isEqualTo(expected);
            assertThat(found.exact()).isTrue();
        }
    }

    private static List<String> terms(PageDoc d) { return java.util.stream.Stream.of(d.title(), d.body()).flatMap(t -> Analyzer.analyze(t).stream()).map(Token::term).toList(); }

    @Test void phrasesNeedTheWordsSideBySide() {
        SplittableRandom r = new SplittableRandom(5);
        for (int i = 0; i < 60; i++) {
            List<Token> t = Analyzer.analyze(DOCS.get(r.nextInt(N)).body());
            int at = r.nextInt(t.size() - 3), n = 2 + r.nextInt(2);
            String phrase = t.subList(at, at + n).stream().map(Token::term).collect(Collectors.joining(" "));
            long expected = DOCS.stream().filter(d -> has(d.title(), phrase) || has(d.body(), phrase)).count();
            assertThat(search(INDEX, '"' + phrase + '"', Mode.ALL, 10, true).matched()).as(phrase).isEqualTo(expected).isPositive();
        }
    }

    private static boolean has(String text, String phrase) { return Analyzer.analyze(text).stream().map(Token::term).collect(Collectors.joining(" ", " ", " ")).contains(" " + phrase + " "); }

    @Test void aPhraseMayRepeatAWordAndNeverCrossesFromTitleToText() {
        ShardIndex i = Pages.index(List.of(PageDoc.of("https://a.test/1", "wick", "glass knock knock joke", 1)), 10);
        assertThat(search(i, "\"knock knock joke\"", Mode.ALL, 5, true).matched()).isEqualTo(1);
        assertThat(search(i, "\"knock joke knock\"", Mode.ALL, 5, true).matched()).isZero();
        assertThat(search(i, "\"wick glass\"", Mode.ALL, 5, true).matched()).isZero();
    }

    @Test void exclusionAndSiteFilterTheResult() {
        long all = search(INDEX, "lantern", Mode.ALL, 10, true).matched(), without = search(INDEX, "lantern -wick", Mode.ALL, 10, true).matched(), both = search(INDEX, "lantern wick", Mode.ALL, 10, true).matched();
        assertThat(without + both).isEqualTo(all);
        long site = DOCS.stream().filter(d -> d.site().equals("lantern-guide.test") && terms(d).contains("wick")).count();
        assertThat(search(INDEX, "wick site:lantern-guide.test", Mode.ANY, 10, true).matched()).isEqualTo(site).isPositive();
        assertThat(search(INDEX, "wick site:nowhere.test", Mode.ALL, 10, true).matched()).isZero();
    }

    @Test void theNumberOfSegmentsDoesNotChangeScores() {
        ShardIndex one = Pages.index(DOCS, N);
        one.setPriors(Pages.priors(N));
        assertThat(search(one, "harbour crane tide", Mode.ANY, 20, true).hits()).isEqualTo(search(INDEX, "harbour crane tide", Mode.ANY, 20, true).hits());
    }

    /** One word, because that is where repeating it helps a cheater most. */
    @Test void linksPushSpamDown() {
        ShardIndex wordsOnly = Pages.index(DOCS, 1500);
        java.util.function.ToLongFunction<ShardIndex> spam = i -> search(i, "lantern", Mode.ANY, 10, true).hits().stream()
                .filter(h -> i.page(h.pageId()).orElseThrow().site().startsWith("best-")).count();
        assertThat(spam.applyAsLong(wordsOnly)).isGreaterThan(spam.applyAsLong(INDEX));
    }

    @Test void atTheDeadlineTheBestSoFarIsReturnedAndMarked() {
        Snapshot s = INDEX.snapshot();
        Query q = QueryParser.parse("the", Mode.ALL);
        SearchResult r = new ShardSearcher(s).search(q, 10, CollectionStats.of(s, q.scored()), () -> true);
        assertThat(r.complete()).isFalse();
        assertThat(r.hits()).hasSize(10);
        assertThat(r.scored()).isLessThan(300);
    }

    @Test void shardsWithSharedCountsGiveTheSameOrderAsOneIndex() {
        ShardIndex whole = Pages.index(DOCS, N);
        List<ShardIndex> shards = java.util.stream.IntStream.range(0, 4).mapToObj(n -> Pages.index(DOCS.stream().filter(d -> PageDoc.shardOf(d.pageId(), 4) == n).toList(), 500)).toList();
        Query q = QueryParser.parse("telescope mirror orbit", Mode.ANY);
        CollectionStats sum = CollectionStats.sum(shards.stream().map(i -> CollectionStats.of(i.snapshot(), q.scored())).toList());
        List<Hit> joined = shards.stream().flatMap(i -> new ShardSearcher(i.snapshot()).search(q, 10, sum, () -> false).hits().stream()).sorted(Hit.BEST_FIRST).limit(10).toList();
        assertThat(joined).isEqualTo(search(whole, "telescope mirror orbit", Mode.ANY, 10, true).hits());
    }
}
