package com.jkbootup.search.core.snippet;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class SnippetMakerTest {
    private static final String FILLER = "nothing to see here at all ".repeat(20);

    @Test void showsThePlaceWithTheMostDifferentWords() {
        String s = SnippetMaker.snippet("The wick. " + FILLER + "A wick behind clean glass. " + FILLER, Set.of("wick", "glass"));
        assertThat(s).contains("<em>wick</em> behind clean <em>glass</em>").startsWith("… ").endsWith(" …");
    }

    @Test void marksEverySpellingOfTheWord() { assertThat(SnippetMaker.snippet("Two Lanterns glow.", Set.of("lantern"))).isEqualTo("Two <em>Lanterns</em> glow"); }

    @Test void textOfAPageCanNeverBecomeMarkup() {
        String s = SnippetMaker.snippet("wick <script>alert('x')</script> & \"wick\"", Set.of("wick", "script"));
        assertThat(s.replace("<em>", "").replace("</em>", "")).doesNotContain("<", ">", "\"", "'");
        assertThat(SnippetMaker.title("<b>wick</b>", Set.of("wick"))).isEqualTo("&lt;b&gt;<em>wick</em>&lt;/b&gt;");
    }

    @Test void copesWithNoHitAndNoText() {
        assertThat(SnippetMaker.snippet("", Set.of("wick"))).isEmpty();
        assertThat(SnippetMaker.snippet("just a page", Set.of("wick"))).isEqualTo("just a page");
    }
}
