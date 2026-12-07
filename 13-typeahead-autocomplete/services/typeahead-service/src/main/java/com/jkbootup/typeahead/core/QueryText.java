package com.jkbootup.typeahead.core;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;

/** One spelling for one query: Unicode NFKC, lower case, single spaces. Suggestions are matched on this form, so "New  YORK" and "new york" are the same query. */
public final class QueryText {
    private QueryText() {}

    private static String clean(String raw) {
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isISOControl(cp)) { space = true; continue; }
            if (space && sb.length() > 0) sb.append(' ');
            space = false;
            sb.appendCodePoint(cp);
        }
        if (space && sb.length() > 0) sb.append(' ');                 // a trailing space is kept here; query() trims it
        return sb.toString();
    }

    /** A completed search, as stored. Empty if it is not a usable query (blank, too long, no letter or digit). */
    public static Optional<String> query(String raw, int maxLength) {
        if (raw == null) return Optional.empty();
        String q = clean(raw).strip();
        if (q.isEmpty() || q.length() > maxLength) return Optional.empty();
        if (q.codePoints().noneMatch(Character::isLetterOrDigit)) return Optional.empty();
        return Optional.of(q);
    }

    /** What the user has typed so far. A trailing space matters ("new " must not match "newark"), so it is kept. Empty string is valid (the overall top suggestions). */
    public static Optional<String> prefix(String raw, int maxLength) {
        if (raw == null) return Optional.of("");
        String p = clean(raw);
        return p.length() > maxLength ? Optional.empty() : Optional.of(p);
    }
}
