# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| feed read availability | 99.95 % |
| feed read p99 | < 100 ms (one Redis range + one database lookup, N1) |
| post-to-visible-in-followers'-feeds p99 (normal authors) | < 5 s |
| cold rebuild p99 | < 500 ms |
| lost posts | 0 (stored before the 201) |
**Signals now:** `http_server_requests_seconds` by route, JVM, Hikari, Lettuce client metrics. **Not yet exported (first additions):** timeline cache hit ratio (built vs rebuilt), fan-out lag and failures, fan-out size distribution, rebuild duration, follower-count of celebrity authors.
| Alert | Condition | Severity |
|---|---|---|
| FeedErrors | 5xx > 0.5 % for 5 min | page |
| FeedLatency | p99 > 200 ms for 10 min | page |
| RebuildStorm | rebuilds per second > 10× normal (Redis lost a shard) | ticket: database load will follow |
| FanoutBacklog | tasks queued or lagging > 30 s | ticket (needs the fan-out metric) |
| RedisMemory | > 80 % | page |
