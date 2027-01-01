package com.jkbootup.search.root;

import java.util.List;

/**
 * @param matched      pages found; "at least" when {@code matchedExactly} is false
 * @param partial      some shard did not answer completely; {@code shardsAnswered} says how many did
 * @param searchedFor  the corrected words, when nothing was found for the words that were typed
 * @param didYouMean   a better spelling, offered but not used
 * @param relaxed      nothing had all the words, so these pages have only some of them
 */
public record SearchResponse(String query, List<Result> results, long matched, boolean matchedExactly, boolean partial, int shards, int shardsAnswered, String searchedFor,
                             String didYouMean, boolean relaxed, int duplicatesHidden, Work work, double tookMs, boolean cached) {
    public record Result(String url, String site, String title, String snippet, double score, double textScore, double linkScore, long crawledAt) { }

    /** What the search cost: pages scored, postings blocks unpacked, and extra calls sent because a leaf was slow. */
    public record Work(long pagesScored, long blocksRead, int hedges, int hedgesWon) { }

    SearchResponse asCached(double tookMs) {
        return new SearchResponse(query, results, matched, matchedExactly, partial, shards, shardsAnswered, searchedFor, didYouMean, relaxed, duplicatesHidden, work, tookMs, true);
    }
}
