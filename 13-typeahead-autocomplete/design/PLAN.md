# Typeahead: plan
1. Radix trie with precomputed top-k at nodes, checked against brute force. ✅
2. Text normalisation (one spelling per query; trailing space kept while typing). ✅
3. Ingest: in-memory counting, batch flush, exponentially decayed counters in PostgreSQL. ✅
4. Snapshots: build off to the side, swap atomically, every node from the same table. ✅
5. HTTP caching: max-age, stale-while-revalidate, ETag/304, edge cache with request coalescing. ✅
6. Safety: minimum popularity, per-user rate limit and dedupe, blocklist. ✅
7. Open: personalisation, typo tolerance, word-level (infix) matching, trending boost from the last hour, multi-language tokenisation, sharding the trie by first characters, real-time incremental updates, A/B ranking, compact (array-encoded) trie for 100M+ queries.
