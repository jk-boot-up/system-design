package com.jkbootup.typeahead.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * An immutable radix (compressed) trie over queries with the best {@code k} completions precomputed at every node whose subtree holds more
 * than {@code k} queries. A lookup walks the prefix (cost proportional to its length, independent of how many queries exist) and reads the
 * answer from the node: no scan, no sort. Subtrees of at most {@code k} queries store nothing and are enumerated on demand (at most k items).
 * <p>
 * Ranking: higher score first; ties by shorter text, then alphabetically. Entry ids ARE ranks (0 = best), so a node's list is just the
 * smallest ids in its subtree and merging lists is merging sorted ints.
 * <p>
 * Built once from a sorted dump of the data and never modified: readers need no locks, and an update is a new trie swapped in atomically.
 */
public final class Trie {
    public record Entry(String text, double score) {}

    public record Hit(String text, double score) {}

    private static final class Node {
        String edge = "";
        Node[] kids = NONE;
        int id = -1;                 // rank of the query that ends exactly here, or -1
        int count;                   // queries in this subtree
        int[] top;                   // best k ids in this subtree, only when count > k
    }

    private static final Node[] NONE = new Node[0];

    private final Node root;
    private final String[] texts;
    private final double[] scores;
    private final int k;

    private Trie(Node root, String[] texts, double[] scores, int k) {
        this.root = root;
        this.texts = texts;
        this.scores = scores;
        this.k = k;
    }

    public int size() { return texts.length; }

    public int k() { return k; }

    public static Trie build(List<Entry> entries, int k) {
        if (k < 1) throw new IllegalArgumentException("k must be at least 1");
        Entry[] ranked = entries.toArray(Entry[]::new);          // (a text appearing twice keeps its best score, below)
        Arrays.sort(ranked, Comparator.comparingDouble((Entry e) -> -e.score()).thenComparingInt(e -> e.text().length()).thenComparing(Entry::text));
        java.util.Set<String> seen = new java.util.HashSet<>();
        ranked = Arrays.stream(ranked).filter(e -> seen.add(e.text())).toArray(Entry[]::new);
        String[] texts = new String[ranked.length];
        double[] scores = new double[ranked.length];
        for (int i = 0; i < ranked.length; i++) {
            texts[i] = ranked[i].text();
            scores[i] = ranked[i].score();
        }
        Integer[] order = new Integer[texts.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, Comparator.comparing((Integer i) -> texts[i]));
        int[] byText = new int[order.length];
        for (int i = 0; i < order.length; i++) byText[i] = order[i];
        Node root = byText.length == 0 ? new Node() : grow(byText, texts, 0, byText.length, 0, k);
        return new Trie(root, texts, scores, k);
    }

    /** Builds the node for the sorted range [lo, hi), whose texts all share their first {@code depth} characters. */
    private static Node grow(int[] byText, String[] texts, int lo, int hi, int depth, int k) {
        Node n = new Node();
        int from = lo;
        if (texts[byText[from]].length() == depth) { n.id = byText[from]; from++; }          // the shortest text sorts first
        List<Node> kids = new ArrayList<>();
        int a = from;
        while (a < hi) {
            char c = texts[byText[a]].charAt(depth);
            int b = a + 1;
            while (b < hi && texts[byText[b]].charAt(depth) == c) b++;
            int lcp = commonPrefix(texts[byText[a]], texts[byText[b - 1]]);                  // sorted: the first and last share what all share
            Node child = grow(byText, texts, a, b, lcp, k);
            child.edge = texts[byText[a]].substring(depth, lcp);
            kids.add(child);
            a = b;
        }
        n.kids = kids.toArray(Node[]::new);
        n.count = (n.id >= 0 ? 1 : 0) + kids.stream().mapToInt(x -> x.count).sum();
        if (n.count > k) {
            int[] cand = new int[(n.id >= 0 ? 1 : 0) + kids.stream().mapToInt(x -> x.top != null ? x.top.length : x.count).sum()];
            int[] pos = {0};
            if (n.id >= 0) cand[pos[0]++] = n.id;
            for (Node kid : kids) {
                if (kid.top != null) for (int id : kid.top) cand[pos[0]++] = id;
                else collect(kid, cand, pos);
            }
            Arrays.sort(cand);
            n.top = Arrays.copyOf(cand, k);
        }
        return n;
    }

    private static void collect(Node n, int[] out, int[] pos) {
        if (n.id >= 0) out[pos[0]++] = n.id;
        for (Node kid : n.kids) collect(kid, out, pos);
    }

    private static int commonPrefix(String a, String b) {
        int n = Math.min(a.length(), b.length()), i = 0;
        while (i < n && a.charAt(i) == b.charAt(i)) i++;
        return i;
    }

    /** The best completions of {@code prefix}, best first, at most {@code limit} (and never more than k). */
    public List<Hit> suggest(String prefix, int limit) {
        int want = Math.min(Math.max(limit, 0), k);
        if (want == 0 || texts.length == 0) return List.of();
        Node n = root;
        int i = 0;
        while (i < prefix.length()) {
            Node child = child(n, prefix.charAt(i));
            if (child == null) return List.of();
            int m = Math.min(child.edge.length(), prefix.length() - i);
            if (!prefix.regionMatches(i, child.edge, 0, m)) return List.of();
            i += m;                                       // m < edge length: the prefix ends inside the edge, the whole child subtree matches
            n = child;
        }
        int[] ids;
        if (n.top != null) ids = n.top;
        else {
            ids = new int[n.count];
            collect(n, ids, new int[] {0});
            Arrays.sort(ids);
        }
        List<Hit> out = new ArrayList<>(Math.min(want, ids.length));
        for (int j = 0; j < ids.length && j < want; j++) out.add(new Hit(texts[ids[j]], scores[ids[j]]));
        return out;
    }

    private static Node child(Node n, char c) {
        Node[] kids = n.kids;
        int lo = 0, hi = kids.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            char e = kids[mid].edge.charAt(0);
            if (e == c) return kids[mid];
            if (e < c) lo = mid + 1; else hi = mid - 1;
        }
        return null;
    }
}
