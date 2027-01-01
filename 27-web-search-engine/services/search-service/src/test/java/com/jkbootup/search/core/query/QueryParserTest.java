package com.jkbootup.search.core.query;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.search.core.query.QueryParser.Mode;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class QueryParserTest {
    @Test void readsWordsPhrasesExclusionsAndSite() {
        Query q = QueryParser.parse("Lanterns \"wick glass\" -oil site:Guide.Test", Mode.ALL);
        assertThat(q.must()).containsExactlyInAnyOrder("lantern", "wick", "glass");
        assertThat(q.phrases()).containsExactly(List.of("wick", "glass"));
        assertThat(q.not()).containsExactly("oil");
        assertThat(q.site()).isEqualTo("guide.test");
    }

    @Test void anyModeAsksForNothingButPhrases() {
        Query q = QueryParser.parse("lantern \"wick glass\"", Mode.ANY);
        assertThat(q.should()).containsExactly("lantern");
        assertThat(q.must()).containsExactly("wick", "glass");
    }

    @Test void relaxingKeepsPhrases() {
        Query q = QueryParser.parse("lantern oil \"wick glass\"", Mode.ALL).relaxed();
        assertThat(q.should()).containsExactlyInAnyOrder("lantern", "oil");
        assertThat(q.must()).containsExactly("wick", "glass");
    }

    @Test void queriesThatMeanTheSameShareOneCacheKey() {
        assertThat(QueryParser.parse("Wick  lanterns", Mode.ALL).canonical()).isEqualTo(QueryParser.parse("lantern wick", Mode.ALL).canonical());
        assertThat(QueryParser.parse("\"wick lantern\"", Mode.ALL).canonical()).isNotEqualTo(QueryParser.parse("\"lantern wick\"", Mode.ALL).canonical());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"", "\"open quote", "- -", "site:", "\"\"", "-\"a b\"", "💡", "((", "a-b-c", "-", "\"-\""})
    void nothingTypedCanBreakIt(String text) { assertThat(QueryParser.parse(text, Mode.ALL)).isNotNull(); }

    @Test void veryLongQueriesAreCut() { assertThat(QueryParser.parse("a b c d e f g h i j k l m n o p q r s t u v w", Mode.ALL).must()).hasSize(QueryParser.MAX_WORDS); }

    @Test void repeatingAWordNeverBeatsItsRarity() {
        Bm25 b = new Bm25(100);
        double idf = Bm25.idf(1000, 10);
        assertThat(b.score(idf, 2, 100) - b.score(idf, 1, 100)).isGreaterThan(b.score(idf, 11, 100) - b.score(idf, 10, 100));
        assertThat(b.score(idf, 1_000_000, 100)).isLessThan(idf);
        assertThat(b.score(idf, 3, 50)).isGreaterThan(b.score(idf, 3, 500));
        assertThat(Bm25.idf(1000, 1000)).isPositive();
    }
}
