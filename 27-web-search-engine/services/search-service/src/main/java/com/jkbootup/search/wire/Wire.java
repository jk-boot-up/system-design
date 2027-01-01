package com.jkbootup.search.wire;

import com.jkbootup.search.core.query.CollectionStats;
import com.jkbootup.search.core.query.Hit;
import com.jkbootup.search.core.query.Query;
import com.jkbootup.search.core.spell.SpellChecker;
import java.util.List;
import java.util.Set;

/** The messages between root and leaf. JSON over HTTP: easy to read with curl; decision record 0008 says when that stops being good enough. */
public final class Wire {
    private Wire() { }

    /** Every call carries the caller's shared secret in this header. */
    public static final String TOKEN = "X-Internal-Token";

    /**
     * The shard that the caller wants to reach. Addresses are given out again when containers start: two leaves that restart together can come back with each other's
     * address. Without this header such a leaf would answer for the wrong shard, and half of the pages would be missing without a word about it.
     */
    public static final String SHARD = "X-Shard";

    /** {@code stats} null: use the counts of the shard itself. {@code budgetMs}: how long the root will still wait; work beyond it is wasted. */
    public record SearchCall(Query query, int k, CollectionStats stats, long budgetMs) { }
    public record SearchAnswer(List<Hit> hits, long matched, boolean exact, boolean complete, long scored, long blocks, long sequence, CollectionStats stats) { }

    public record StatsCall(Set<String> terms) { }

    public record SnippetCall(List<Long> pageIds, Set<String> terms) { }
    public record SnippetAnswer(List<Snippet> pages) { }
    public record Snippet(long pageId, String url, String site, String title, String snippet, long crawledAt) { }

    public record SuggestCall(String word) { }
    public record SuggestAnswer(List<SpellChecker.Candidate> candidates) { }

    public record Status(int shard, boolean ready, long sequence, long searchable, long committed, long head, long lag, int pages, int deadPages, int segments, long bytes, long rankVersion) { }

    /** Slows a leaf down on purpose: each search waits {@code delayMs} with the given probability. */
    public record Fault(long delayMs, double probability) { }
}
