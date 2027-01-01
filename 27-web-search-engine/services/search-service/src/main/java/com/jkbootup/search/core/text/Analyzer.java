package com.jkbootup.search.core.text;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns text into index terms. The same code must run on pages and on queries: a page indexed as "lantern" is never found by a query that is
 * left as "lanterns".
 *
 * <p>No stop-word list. Leaving out "the" would save postings but make the phrase "the who" impossible to find, and block-max pruning already
 * makes very common words cheap (see decision record 0005).
 */
public final class Analyzer {
    /** Longer "words" are encoded data, not language. They would only bloat the dictionary. */
    static final int MAX_TERM = 40;

    private Analyzer() { }

    public static List<Token> analyze(String text) {
        List<Token> out = new ArrayList<>(Math.max(8, text.length() / 6));
        int position = 0, i = 0, n = text.length();
        while (i < n) {
            int cp = text.codePointAt(i);
            if (!Character.isLetterOrDigit(cp)) { i += Character.charCount(cp); continue; }
            int start = i;
            while (i < n) {
                cp = text.codePointAt(i);
                boolean inside = Character.isLetterOrDigit(cp) || Character.getType(cp) == Character.NON_SPACING_MARK
                        || ((cp == '\'' || cp == '\u2019') && i + 1 < n && Character.isLetter(text.charAt(i + 1)));
                if (!inside) break;
                i += Character.charCount(cp);
            }
            String term = normalize(text.substring(start, i));
            // The position advances even for a dropped word, so that a phrase never matches across the hole.
            if (!term.isEmpty() && term.length() <= MAX_TERM) out.add(new Token(term, position, start, i));
            position++;
        }
        return out;
    }

    /** One word to its index form: compatibility forms unified, accents removed, lower case, possessive and plural endings cut. */
    public static String normalize(String word) {
        boolean ascii = true;
        for (int i = 0; i < word.length(); i++) if (word.charAt(i) >= 128) { ascii = false; break; }
        if (!ascii) {
            word = Normalizer.normalize(word.replace('\u2019', '\''), Normalizer.Form.NFKD);
            StringBuilder b = new StringBuilder(word.length());
            word.codePoints().filter(c -> Character.getType(c) != Character.NON_SPACING_MARK).forEach(b::appendCodePoint);
            word = b.toString();
        }
        word = word.toLowerCase(java.util.Locale.ROOT);
        if (word.endsWith("'s")) word = word.substring(0, word.length() - 2);
        return singular(word.indexOf('\'') < 0 ? word : word.replace("'", ""));
    }

    /**
     * Only plurals are folded. A stronger stemmer finds more pages but joins words with different meanings; a wrong join cannot be undone at
     * query time, whereas a missing synonym can still be added there.
     */
    static String singular(String w) {
        int n = w.length();
        if (n < 4 || w.charAt(n - 1) != 's') return w;
        if (w.endsWith("ss") || w.endsWith("us") || w.endsWith("is")) return w;
        if (w.endsWith("ies")) return n > 4 ? w.substring(0, n - 3) + "y" : w;
        if (w.endsWith("sses") || w.endsWith("shes") || w.endsWith("ches") || w.endsWith("xes")) return w.substring(0, n - 2);
        return w.substring(0, n - 1);
    }
}
