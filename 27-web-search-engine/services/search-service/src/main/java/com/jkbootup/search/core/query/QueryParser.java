package com.jkbootup.search.core.query;

import com.jkbootup.search.core.text.Analyzer;
import com.jkbootup.search.core.text.Token;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Reads what a person types: words, {@code "an exact phrase"}, {@code -unwanted}, {@code site:example.test}. There is no wrong syntax; odd signs are ignored. */
public final class QueryParser {
    public enum Mode { ALL, ANY }

    /** More words than this make a query slow and hardly better. */
    public static final int MAX_WORDS = 16;

    private QueryParser() { }

    public static Query parse(String text, Mode mode) {
        Set<String> words = new LinkedHashSet<>(), kept = new LinkedHashSet<>(), not = new LinkedHashSet<>();
        List<List<String>> phrases = new ArrayList<>();
        String site = null;
        int i = 0, n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) { i++; continue; }
            boolean negative = c == '-' && i + 1 < n && !Character.isWhitespace(text.charAt(i + 1));
            if (negative) i++;
            int end;
            String piece;
            boolean quoted = text.charAt(i) == '"';
            if (quoted) {
                end = text.indexOf('"', i + 1);
                if (end < 0) end = n;                             // a quote left open runs to the end
                piece = text.substring(i + 1, end);
                end = Math.min(n, end + 1);
            } else {
                end = i;
                while (end < n && !Character.isWhitespace(text.charAt(end)) && text.charAt(end) != '"') end++;
                piece = text.substring(i, end);
            }
            i = end;
            if (!quoted && !negative && piece.toLowerCase(Locale.ROOT).startsWith("site:") && piece.length() > 5) {
                site = piece.substring(5).toLowerCase(Locale.ROOT);
                continue;
            }
            List<String> terms = Analyzer.analyze(piece).stream().map(Token::term).toList();
            if (negative) { if (terms.size() == 1) not.add(terms.getFirst()); }
            // "e-mail" typed without quotes is still two neighbouring words, so it is searched as a phrase.
            else if (terms.size() > 1 && kept.size() + terms.size() <= MAX_WORDS) { phrases.add(terms); kept.addAll(terms); }
            else for (String t : terms) if (words.size() + kept.size() < MAX_WORDS) words.add(t);
        }
        words.removeAll(kept);
        if (mode == Mode.ALL) { kept.addAll(words); words.clear(); }
        return new Query(List.copyOf(words), List.copyOf(kept), List.copyOf(phrases), List.copyOf(not), site);
    }
}
