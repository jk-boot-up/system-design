package com.jkbootup.search.core.text;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AnalyzerTest {
    private static List<String> terms(String s) { return Analyzer.analyze(s).stream().map(Token::term).toList(); }

    @ParameterizedTest
    @CsvSource({"Lanterns,lantern", "Berries,berry", "Brushes,brush", "Boxes,box", "Glass,glass", "Compass,compass", "Focus,focus", "Axis,axis", "Gas,gas", "Café,cafe", "ﬁre,fire", "Keeper’s,keeper", "keeper's,keeper"})
    void foldsSpellingsOfTheSameWord(String typed, String term) { assertThat(terms(typed)).containsExactly(term); }

    @Test void keepsWhereEachWordStands() {
        String text = "The old lanterns, glowing.";
        List<Token> t = Analyzer.analyze(text);
        assertThat(t).extracting(Token::position).containsExactly(0, 1, 2, 3);
        assertThat(text.substring(t.get(2).start(), t.get(2).end())).isEqualTo("lanterns");
    }

    @Test void aDroppedWordLeavesAHole() {
        assertThat(Analyzer.analyze("wick " + "x".repeat(60) + " glass")).extracting(Token::position).containsExactly(0, 2);
    }

    @Test void keepsVeryCommonWords() { assertThat(terms("The who")).containsExactly("the", "who"); }

    @Test void similarTextsGetCloseFingerprints() {
        String base = "The old lantern needs a clean wick and the glass keeps the flame steady in the wind. ".repeat(6);
        long a = SimHash.of(Analyzer.analyze(base)), copy = SimHash.of(Analyzer.analyze(base + " Copied page.")), other = SimHash.of(Analyzer.analyze("A bicycle chain moves the wheel when the pedal turns, and the brake holds it."));
        assertThat(SimHash.near(a, copy)).isTrue();
        assertThat(SimHash.near(a, other)).isFalse();
    }
}
