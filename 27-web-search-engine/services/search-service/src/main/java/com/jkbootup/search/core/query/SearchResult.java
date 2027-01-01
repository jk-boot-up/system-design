package com.jkbootup.search.core.query;

import java.util.List;

/**
 * @param matched  pages found; a lower limit when {@code exact} is false, because pruning skips pages without looking at them
 * @param complete false when the deadline ended the search early
 * @param scored   pages whose score was computed, and {@code blocks} postings blocks unpacked: the work that was done
 */
public record SearchResult(List<Hit> hits, long matched, boolean exact, boolean complete, long scored, long blocks) { }
