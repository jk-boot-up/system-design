# 14 Capacity and performance

## Budget
Redirect p99 under 50 ms server side (SPEC N1); creation p99 under 200 ms (N2).

## Measured (this laptop: 12 logical CPUs, Docker Desktop on Windows, all containers on one machine, warm cache)
`java tests/performance/RedirectLoadTest.java` against the compose stack, 500 links, random key per request, 302 expected.

| Concurrency | Redirects/s | p50 | p99 | p99.9 | Verdict |
|---:|---:|---:|---:|---:|---|
| 4 | 1,429 | 2.6 ms | 6.7 ms | 11.5 ms | within budget |
| 32 | 6,652 | 3.8 ms | 16.8 ms | 33.5 ms | within budget |

At 32 concurrent, redirect-service used ~11 % CPU; the Kafka broker used ~146 % (it ingests every click, on a laptop, in Docker). The
click path never waits on Kafka (bounded queue, drop-and-count), so this load does not show up in redirect latency.

**What this does and does not show.** The peak target of 20,000 redirects/s (SPEC §3) was **not** reached or measured: the
load generator and Docker Desktop's network path on Windows cap the run at roughly 7 k/s while the services are mostly idle. These are
regression guards for the code path, not capacity claims. Creation latency was not load-tested.

## Redirect budget by layer (design, not yet measured per layer)
In-process hit: microseconds. Redis hit: one round trip. Database fallback: one indexed primary-key read on a replica.

## Next
Run the load test from a Linux host against a real cluster at 20 k/s; add a creation load test; record cache hit ratio from
`redirect_resolve_total{source}`.
