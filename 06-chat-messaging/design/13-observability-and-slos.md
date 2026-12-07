# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| send availability (ack returned) | 99.95 % |
| send-to-ack latency p99 | < 150 ms |
| send-to-delivery latency (sender's ack → receiver's frame, same region) p99 | < 500 ms |
| messages lost after ack | 0 |
| sequence gaps seen by clients after sync | 0 |
**Signals now:** `http_server_requests_seconds`, JVM, Hikari, Lettuce/Redis client metrics where enabled. **Not yet exported (first additions):** open connections per node, messages sent per second, ack latency histogram, fan-out publish failures, connections closed by cause (flood, slow consumer, bad frame), presence size.
| Alert | Condition | Severity |
|---|---|---|
| SendErrors | `INTERNAL` error frames or 5xx > 0.5 % for 5 min | page |
| ConnectionsNearLimit | connections per node > 80 % of 50 000 | ticket (scale out) |
| RedisDown | Redis client errors sustained | page (live delivery off; sends still stored) |
| DbLatency | commit p99 > 100 ms | page |
| ReconnectStorm | new connections per second > 5× the baseline | ticket |
