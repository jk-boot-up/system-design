# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| paste create availability (2xx ÷ non-4xx) | 99.9 % with one node down |
| paste read p99 / create p99 | < 50 ms / < 100 ms inside the cluster (design targets) |
| quorum failures (`503 QUORUM_NOT_REACHED`) | < 0.1 % of operations |
| time for a returned node to catch up | hints drained within 1 minute |
| data loss | zero for single-node failures (verified by the smoke test: a node stopped, 20 writes, node returned, 14 of 20 hints delivered the rest by read repair/reads) |
**Signals now:** `kv_keys` (per node), `kv_hints_pending`, `kv_hints_delivered_total`, `kv_expired_purged_total`, `http_server_requests_seconds` by route and status, JVM metrics.
| Alert | Condition | Severity |
|---|---|---|
| NodeDown | a node's `/actuator/health` failing for 1 min | ticket (page if two) |
| HintsStuck | `kv_hints_pending` > 1 000 for 10 min, or growing | page: a replica is not coming back |
| QuorumErrors | 503 share > 1 % for 5 min | page |
| KeysImbalance | one node holds < 70 % or > 130 % of the mean `kv_keys` | ticket |
| MemoryHigh | heap > 80 % | page (memory-only store) |
