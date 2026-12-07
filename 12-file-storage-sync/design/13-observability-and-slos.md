# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| commit availability | 99.9 % |
| commit latency p99 (chunks already uploaded) | < 200 ms |
| propagation: commit → another device sees it (long poll) p99 | < 2 s |
| chunks referenced by a version but missing in storage | 0 (GC order and locks) |
| journal gaps | 0 |
**Signals now:** `GET /stats` (counts of chunks, versions, bytes) and `GET /usage`, `http_server_requests_seconds`, JVM, Hikari. **Not yet exported (first additions):** bytes uploaded vs bytes deduplicated (dedup ratio), conflicts per commit, long-poll wait time, GC chunks and bytes removed, GC duration and lock wait, `CHUNK_LOST` count.
| Alert | Condition | Severity |
|---|---|---|
| ChunkLost | any `CHUNK_LOST` downloads | page (storage integrity) |
| GcStuck | GC has not finished for > 1 h | ticket |
| CommitErrors | 5xx > 0.5 % for 5 min | page |
| ConflictSpike | conflicts ÷ commits > 5 % | ticket (a client bug, or a clock/base problem) |
| StorageGrowth | orphan bytes (stored but unreferenced) > 10 % | ticket |
