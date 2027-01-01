package com.jkbootup.search.core.spell;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.search.core.index.Pages;
import com.jkbootup.search.core.index.Segment;
import com.jkbootup.search.core.index.ShardIndex;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SpellCheckerTest {
    private static final ShardIndex INDEX = Pages.index(Pages.generated(3000), 3000);

    @ParameterizedTest
    @CsvSource({"lantren,lantern", "telescpoe,telescope", "volcanno,volcano", "biycle,bicycle", "harbor,harbour", "vioiln,violin"})
    void findsTheWordThatWasMeant(String typed, String meant) { assertThat(SpellChecker.suggest(INDEX.snapshot(), typed, 5).getFirst().term()).isEqualTo(meant); }

    /** Jumping over parts of the dictionary must find the same words as comparing with every single one. */
    @Test void agreesWithComparingEveryWord() {
        Segment s = INDEX.snapshot().parts().getFirst().segment();
        SplittableRandom r = new SplittableRandom(21);
        for (int i = 0; i < 150; i++) {
            StringBuilder w = new StringBuilder(s.term(r.nextInt(s.termCount())));
            if (w.indexOf(":") >= 0) continue;
            for (int edits = r.nextInt(3); edits > 0 && w.length() > 1; edits--) {
                int at = r.nextInt(w.length());
                switch (r.nextInt(3)) { case 0 -> w.deleteCharAt(at); case 1 -> w.insert(at, (char) ('a' + r.nextInt(26))); default -> w.setCharAt(at, (char) ('a' + r.nextInt(26))); }
            }
            String word = w.toString();
            Map<String, Integer> expected = new TreeMap<>(), found = new TreeMap<>();
            for (int t = 0; t < s.termCount(); t++) { int d = distance(word, s.term(t)); if (d <= 2 && s.term(t).indexOf(':') < 0) expected.put(s.term(t), d); }
            Map<String, SpellChecker.Candidate> out = new HashMap<>();
            SpellChecker.scan(s, word, 2, out);
            out.forEach((k, c) -> found.put(k, c.distance()));
            assertThat(found).as(word).isEqualTo(expected);
        }
    }

    private static int distance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) for (int j = 0; j <= b.length(); j++) {
            if (i == 0 || j == 0) { d[i][j] = i + j; continue; }
            d[i][j] = Math.min(Math.min(d[i - 1][j], d[i][j - 1]) + 1, d[i - 1][j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
        }
        return d[a.length()][b.length()];
    }

    @Test void veryShortWordsAreLeftAlone() { assertThat(SpellChecker.suggest(INDEX.snapshot(), "zq", 5)).isEmpty(); }

    @Test void countsOfTheShardsAreAdded() {
        var c = SpellChecker.combine(List.of(List.of(new SpellChecker.Candidate("wick", 1, 4), new SpellChecker.Candidate("pick", 1, 6)), List.of(new SpellChecker.Candidate("wick", 1, 5))), 5);
        assertThat(c).extracting(SpellChecker.Candidate::term).containsExactly("wick", "pick");
        assertThat(c.getFirst().pages()).isEqualTo(9);
    }
}
