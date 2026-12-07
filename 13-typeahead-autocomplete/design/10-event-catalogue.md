# 10 Event and message catalogue
| Message | Medium | Notes |
|---|---|---|
| Search completed | `POST /api/v1/searches {query}` | the only input signal; counted, not logged per user |
| Count batch | one SQL upsert per node per second | `score = old × 0.5^(Δt/half-life) + n` |
| Data version | ETag on `/suggest` | row count + last update + blocklist hash; changes after a rebuild that saw new data |
| Block / unblock | `POST/DELETE /api/v1/admin/blocked` | takes effect at the next rebuild (≤ 30 s) or `POST /admin/rebuild` |
Open item: publish searches to a log (one topic partitioned by query hash) and aggregate in a stream processor instead of direct upserts: the right move beyond a few thousand searches per second; the trie build stays the same.
