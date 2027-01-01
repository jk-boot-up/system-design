package com.jkbootup.search.core.spell;

import com.jkbootup.search.core.index.Segment;
import com.jkbootup.search.core.index.Snapshot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds words of the index that are close to a misspelled one. The dictionary is sorted, so neighbours share their beginning; the table of edit
 * distances is kept from word to word and only the rows after the shared beginning are computed again. When a beginning is already too far away, all
 * words that start with it are jumped over with one binary search.
 */
public final class SpellChecker {
    /** A word of the index, how many edits it is away, and in how many pages it stands. */
    public record Candidate(String term, int distance, long pages) { }

    /** Fewer edits first, then the word that more pages use. A word used only once is likely to be somebody else's typing mistake. */
    public static final Comparator<Candidate> BEST_FIRST =
            Comparator.comparingInt(Candidate::distance).thenComparing(Comparator.comparingLong(Candidate::pages).reversed()).thenComparing(Candidate::term);

    private SpellChecker() { }

    /** Short words are corrected with one edit only: with two, nearly every short word is close to every other. */
    public static int allowedEdits(String word) { return word.length() < 3 ? 0 : word.length() < 6 ? 1 : 2; }

    public static List<Candidate> suggest(Snapshot snapshot, String word, int limit) {
        int max = allowedEdits(word);
        if (max == 0) return List.of();
        Map<String, Candidate> found = new HashMap<>();
        for (Snapshot.Part p : snapshot.parts()) scan(p.segment(), word, max, found);
        return best(found.values(), limit);
    }

    /** Puts the answers of several shards together: the same word is counted over all of them. */
    public static List<Candidate> combine(List<List<Candidate>> shards, int limit) {
        Map<String, Candidate> all = new HashMap<>();
        for (List<Candidate> s : shards) for (Candidate c : s) add(all, c);
        return best(all.values(), limit);
    }

    private static List<Candidate> best(java.util.Collection<Candidate> all, int limit) {
        List<Candidate> list = new ArrayList<>(all);
        list.sort(BEST_FIRST);
        return List.copyOf(list.subList(0, Math.min(limit, list.size())));
    }

    private static void add(Map<String, Candidate> to, Candidate c) {
        to.merge(c.term(), c, (a, b) -> new Candidate(a.term(), a.distance(), a.pages() + b.pages()));
    }

    static void scan(Segment s, String word, int max, Map<String, Candidate> out) {
        int m = word.length();
        int[][] rows = new int[m + max + 2][m + 1];
        for (int j = 0; j <= m; j++) rows[0][j] = j;
        String before = "";
        int valid = 0;                                            // rows[0..valid] belong to the beginning that is shared with the last word
        for (int t = 0; t < s.termCount(); ) {
            String term = s.term(t);
            int shared = 0, common = Math.min(Math.min(before.length(), term.length()), valid);
            while (shared < common && before.charAt(shared) == term.charAt(shared)) shared++;
            int i = shared, dead = -1;
            for (; i < term.length(); i++) {
                if (i + 1 >= rows.length) { dead = i; break; }    // longer than the word plus all allowed edits
                int least = row(rows, i + 1, term, word);
                if (least > max) { dead = i; break; }
            }
            before = term;
            if (dead < 0) {
                valid = term.length();
                if (rows[valid][m] <= max && term.indexOf(':') < 0) add(out, new Candidate(term, rows[valid][m], s.df(t)));
                t++;
            } else {
                valid = dead;
                t = behind(s, t, term.substring(0, dead + 1));
            }
        }
    }

    /** One more letter of the term: insert, leave out, exchange, or swap two neighbours, each one edit. Returns the smallest number in the row. */
    private static int row(int[][] rows, int i, String term, String word) {
        int[] up = rows[i - 1], now = rows[i];
        char c = term.charAt(i - 1);
        int least = now[0] = i;
        for (int j = 1; j < now.length; j++) {
            int v = Math.min(Math.min(up[j], now[j - 1]) + 1, up[j - 1] + (word.charAt(j - 1) == c ? 0 : 1));
            if (i > 1 && j > 1 && word.charAt(j - 2) == c && word.charAt(j - 1) == term.charAt(i - 2)) v = Math.min(v, rows[i - 2][j - 2] + 1);
            now[j] = v;
            least = Math.min(least, v);
        }
        // A swap can still rescue the next row from the one above, so that row has a say too.
        return i > 1 ? Math.min(least, minimum(up)) : least;
    }

    private static int minimum(int[] row) { int m = row[0]; for (int v : row) m = Math.min(m, v); return m; }

    /** Number of the first term after {@code from} that does not start with the prefix. */
    private static int behind(Segment s, int from, String prefix) {
        int lo = from + 1, hi = s.termCount();
        while (lo < hi) {
            int mid = lo + hi >>> 1;
            if (s.term(mid).startsWith(prefix)) lo = mid + 1; else hi = mid;
        }
        return lo;
    }
}
