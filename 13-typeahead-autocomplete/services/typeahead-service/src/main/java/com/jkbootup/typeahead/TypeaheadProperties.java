package com.jkbootup.typeahead;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param maxK                  suggestions precomputed per trie node, and the most a request may ask for
 * @param halfLife              a query's popularity halves every half-life without new searches
 * @param minScore              a query must reach this decayed score before it is ever suggested (rare queries may be private)
 * @param rebuildInterval       how often a node checks whether the data changed and rebuilds its trie
 * @param maxSnapshotAge        rebuild at least this often, so decay is applied even when no new search arrives
 * @param userSearchesPerMinute searches counted per user per minute (poisoning defence)
 * @param dedupeWindow          the same user repeating the same query within this window counts once
 * @param bufferMax             distinct queries held in memory between flushes; beyond this, new ones are dropped
 * @param cacheMaxAge           how long browsers and the edge may reuse a suggestion response
 */
@ConfigurationProperties("typeahead")
public record TypeaheadProperties(String tokenSecret, boolean devTokens, Duration tokenTtl, List<String> adminUsers, int maxK, Duration halfLife, double minScore, Duration rebuildInterval,
                                  Duration maxSnapshotAge, int maxQueryLength, int userSearchesPerMinute, Duration dedupeWindow, int bufferMax, Duration flushInterval, Duration cacheMaxAge, boolean jobsEnabled) {
    public TypeaheadProperties {
        if (tokenSecret == null || tokenSecret.length() < 32) throw new IllegalArgumentException("typeahead.token-secret must be at least 32 characters");
        if (maxK < 1 || maxK > 50) throw new IllegalArgumentException("typeahead.max-k must be 1-50");
    }
}
