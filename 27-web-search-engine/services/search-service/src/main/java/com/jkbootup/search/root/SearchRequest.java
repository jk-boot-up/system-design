package com.jkbootup.search.root;

import com.jkbootup.search.core.query.QueryParser;

/** {@code globalStats}: count words over all shards in an extra round. {@code hedge} and {@code cache} are switches for measurements only. */
public record SearchRequest(String text, int from, int size, QueryParser.Mode mode, boolean globalStats, boolean hedge, boolean cache) { }
