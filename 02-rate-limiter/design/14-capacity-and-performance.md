# 14 Capacity and performance

## Budget
Decision latency p99 under 5 ms, measured at the caller, with a Redis round trip inside it (SPEC N1).

## Measured (this laptop: 12 logical CPUs, Docker Desktop on Windows, service and Redis in containers, one Redis)
`java tests/performance/LoadTest.java http://localhost:19180 <seconds> <concurrency> 10000 5` against the compose stack.

| Concurrency | Requests/s | p50 | p99 | p99.9 | Verdict |
|---:|---:|---:|---:|---:|---|
| 4 | 1,496 | 2.45 ms | 4.65 ms | 9.5 ms | within the 5 ms budget |
| 16 | 3,865 | 3.86 ms | 8.46 ms | 12.5 ms | over budget |
| 64 | 3,489 | 16.1 ms | 48.6 ms | 85.9 ms | over budget |

During these runs the service container used about 3.6 % CPU and Redis 0.4 %. The ceiling of roughly 3.8 k requests/s is
therefore the **load generator and Docker Desktop's network path on Windows**, not the limiter: latency grows with concurrency
(queueing at the client) while the servers stay idle. These numbers are a regression guard for the code path, **not a capacity
claim**. The 200 k decisions/s target in the SPEC needs a Linux load generator on separate hardware; until that run exists the
capacity figures in SPEC §3 remain estimates.

## What was fixed because of the measurement
The first decision after start-up was answered by the local fallback (`degraded: true`): connecting and loading the Lua scripts
exceeded the 50 ms store timeout. A start-up warm-up now connects and loads both scripts before the pod reports ready.

## Next
Run the load test from a Linux host against a real cluster; record shard count and Redis CPU at 50 k, 100 k and 200 k decisions/s.
