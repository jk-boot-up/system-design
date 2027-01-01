package com.jkbootup.search.core.snippet;

import com.jkbootup.search.core.text.Analyzer;
import com.jkbootup.search.core.text.Token;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cuts the part out of a page that best explains why it was found: the window of words with the most different query words, then the most hits.
 * The result is safe HTML: the text of the page is escaped, only the {@code <em>} marks are ours.
 */
public final class SnippetMaker {
    static final int WINDOW = 32;

    private SnippetMaker() { }

    public static String snippet(String body, Set<String> query) {
        List<Token> tokens = Analyzer.analyze(body);
        if (tokens.isEmpty()) return "";
        Map<String, Integer> inside = new HashMap<>();
        int best = 0, bestScore = -1, hits = 0;
        for (int end = 0; end < tokens.size(); end++) {           // slide the window by one word: one enters, one leaves
            String in = tokens.get(end).term();
            if (query.contains(in)) { inside.merge(in, 1, Integer::sum); hits++; }
            int start = end - WINDOW + 1;
            if (start > 0) {
                String out = tokens.get(start - 1).term();
                if (query.contains(out)) { inside.computeIfPresent(out, (k, n) -> n == 1 ? null : n - 1); hits--; }
            }
            int score = inside.size() * 1000 + hits;
            if (score > bestScore) { bestScore = score; best = Math.max(0, start); }
        }
        // Text before the hits helps more than a cut right at them, so the window is moved a little to centre them.
        int from = best, to = Math.min(tokens.size(), from + WINDOW);
        int first = from;
        while (first < to && !query.contains(tokens.get(first).term())) first++;
        int last = to - 1;
        while (last > first && !query.contains(tokens.get(last).term())) last--;
        if (first < to) from = Math.max(0, Math.min(first - (WINDOW - (last - first + 1)) / 2, tokens.size() - WINDOW));
        to = Math.min(tokens.size(), from + WINDOW);
        String text = mark(body, tokens.subList(from, to), query, tokens.get(from).start(), tokens.get(to - 1).end());
        return (from > 0 ? "… " : "") + text + (to < tokens.size() ? " …" : "");
    }

    public static String title(String title, Set<String> query) { return mark(title, Analyzer.analyze(title), query, 0, title.length()); }

    private static String mark(String text, List<Token> tokens, Set<String> query, int from, int to) {
        StringBuilder b = new StringBuilder();
        int at = from;
        for (Token t : tokens) {
            if (!query.contains(t.term())) continue;
            escape(text, at, t.start(), b);
            b.append("<em>");
            escape(text, t.start(), t.end(), b);
            b.append("</em>");
            at = t.end();
        }
        escape(text, at, to, b);
        return b.toString();
    }

    private static void escape(String s, int from, int to, StringBuilder b) {
        for (int i = from; i < to; i++)
            switch (s.charAt(i)) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&#39;");
                default -> b.append(s.charAt(i));
            }
    }
}
