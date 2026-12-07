# Rate limiter: system design specification

| | |
|---|---|
| Status | Draft 1 |
| Scope | Per-key request limiting for APIs: decide, report, shed |
| Stack | Java 25, Spring Boot 4.2, Redis 8 (Lua), Kubernetes |

## 1. Problem statement

Protect services from abuse and overload, and share capacity fairly: limit how often a caller (identified by a key) may do
something. The limiter sits on the hot path of every request, so it must add almost no latency, must not become the reason the
system is down, and must stay correct when many gateway instances check the same key at once.

## 2. Requirements

### 2.1 Functional
| ID | Requirement |
|---|---|
| F1 | Check a key against a named rule and return allow or deny, with limit, remaining, and time to retry. |
| F2 | Rules: algorithm, rate, period, burst; selectable per route, client tier, or key kind; changeable without a deploy. |
| F3 | Algorithms: token bucket (bursts allowed) and sliding-window counter (smooth, memory-cheap). |
| F4 | Weighted requests: a call may cost more than one unit. |
| F5 | Denied responses use HTTP 429 with `Retry-After` and the IETF `RateLimit` headers. |
| F6 | Per-rule failure policy when the backing store is unreachable: fail-open (default) or fail-closed. |

### 2.2 Non-functional
| ID | Requirement |
|---|---|
| N1 | Decision latency p99 < 5 ms end to end inside the cluster (one Redis round trip). |
| N2 | Correct under concurrency: N parallel callers with one key never exceed the limit by more than the burst. |
| N3 | No clock trust in callers: all timing from one clock source per key (Redis `TIME`). |
| N4 | Bounded memory: idle keys expire by themselves. |
| N5 | Limiter outage never causes more than a degraded mode (local limits) for fail-open rules. |
| N6 | Horizontal scale: shard keys across Redis nodes with no cross-key operation. |

### 2.3 Out of scope (first version)
Global cross-region exact limits, billing-grade metering, adaptive/AIMD load shedding (listed as an extension).

## 3. Capacity estimates

| Quantity | Value | Derivation |
|---|---|---|
| Protected API traffic | 200 k requests/s peak | assumption (a large public API) |
| Decisions | 200 k/s | one per request |
| Redis cost | ~1 Lua call per decision, ~100 k/s per core-bound shard | measured range for small scripts |
| Shards | 4 primaries at peak (2× headroom) | 200 k / 100 k, ×2 |
| Keys | 10 M active | 10 M users × 1–3 rules |
| Memory per key | ~100 B (hash with 2 fields + overhead) | token bucket state |
| Total memory | ≈ 1–3 GB across shards | 10 M × 100–300 B |

## 4. Algorithms

| Algorithm | State | Bursts | Accuracy | Used for |
|---|---|---|---|---|
| **Token bucket** | tokens, last refill | yes, up to capacity | exact | default; APIs with legitimate bursts |
| **Sliding-window counter** | current and previous window counts | at most the limit per window | approximate (weighted by window overlap, usually within a few percent) | smooth limits, login attempts |
| Fixed window | one counter | up to 2× at a boundary | exact per window | rejected: boundary burst |
| Sliding-window log | one entry per request | no | exact | rejected: memory O(requests) |
| Leaky bucket | queue | no | exact | rejected: needs queueing, adds latency |

Token bucket: tokens refill continuously at `limit / period`, capped at `burst`. A request costing `c` is allowed if
`tokens ≥ c`. Retry-after = time until `c` tokens exist. Sliding-window counter: estimate =
`previous × (1 − elapsed/window) + current`; allowed if `estimate + c ≤ limit`.

## 5. Architecture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>

Placement options and the choice are in [01](01-high-level-design.md) and [ADR 0003](adr/0003-placement.md): the limiter is a
separate decision service with a thin client in each gateway, so rules and algorithms change in one place.

## 6. Key flows

**Check.** Gateway → `POST /api/v1/decisions {rule, key, cost}`. The service resolves the rule, picks the Redis shard by hash of
the key (client-side sharding over a cluster hash tag `{key}`), runs the algorithm script, answers. The script reads `TIME`,
computes the new state, writes it with a TTL, and returns `[allowed, remaining, retry_after_ms, reset_after_ms]` atomically.

**Deny.** Gateway answers 429 with `Retry-After` (seconds, rounded up) and `RateLimit-Limit`, `RateLimit-Remaining`,
`RateLimit-Reset` headers.

**Redis failure.** Circuit breaker opens after repeated errors or timeouts (50 ms). Fail-open rules are answered by a
per-instance in-memory limiter at `limit / instances` (a conservative local approximation); fail-closed rules answer 503.

## 7. Data design
Redis hash per (rule, key): `rl:{<key>}:<rule>`; TTL = time to full refill (token bucket) or two windows (sliding). Details in
[04](04-database-design.md). Rules live in a PostgreSQL table, cached in memory, refreshed every 10 s (planned); the first
version reads them from configuration.

## 8. Cross-cutting concerns
| Concern | Approach |
|---|---|
| Atomicity | One Lua script per decision; no read-modify-write from the client |
| Time | Only Redis `TIME` inside the script (clock skew between callers is irrelevant) |
| Hot keys | One key is one shard; a single abusive key cannot overload a shard beyond its own limit because denials are cheap; extreme hot keys get a local pre-filter |
| Observability | decisions by rule and outcome, latency histogram, fallback activations, circuit state |
| Security | Rule names and keys are validated and length-limited; keys are hashed before they reach Redis if they contain PII |

## 9. Failure modes
| Failure | Effect | Mitigation |
|---|---|---|
| Redis shard down | Keys on it undecidable | Circuit breaker; fail-open local limits or fail-closed per rule |
| Redis failover | Brief state loss: counters reset | Accepted: limits become briefly lenient |
| Clock jump on Redis | Wrong refill | Script clamps negative elapsed to 0 |
| Rule misconfiguration | Everyone denied | Rule validation on load; keep last good rules |
| Thundering herd after outage | Burst on recovery | Token buckets start full only when the key is new |

## 10. Extensions
Adaptive limits driven by backend latency, per-region quotas with periodic reconciliation, billing-grade usage metering.
