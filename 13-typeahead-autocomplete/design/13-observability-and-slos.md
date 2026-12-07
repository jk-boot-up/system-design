# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| suggest availability | 99.95 % (edge serves stale when nodes fail) |
| suggest latency at the node p99 | < 10 ms (N1); measured by the trie micro-benchmark, not under production load |
| edge hit ratio | > 95 % |
| time from a search to its effect | < 1 minute (1 s flush + ≤ 30 s rebuild + ≤ 90 s edge staleness) |
| blocked term still visible | < 2 minutes after blocking |
**Signals now:** `GET /admin/stats` (queries in the trie, build time, snapshot age, buffered searches), `http_server_requests_seconds`, JVM, Hikari, nginx cache status. **Not yet exported (first additions):** snapshot age gauge, rebuild duration and failures, buffer size and drops, searches accepted vs throttled.
| Alert | Condition | Severity |
|---|---|---|
| SnapshotStale | snapshot older than 15 min (limit is 10) | page |
| BufferNearCap | > 80 % of 100 000 | ticket (flush failing or a flood) |
| RebuildFailures | repeated failures | ticket |
| NotReady | pods not ready for > 5 min | page |
| LowHitRatio | edge hit ratio < 80 % | ticket |
