# 01 High-level design

## Where to put the limiter
| Option | For | Against |
|---|---|---|
| In each service (library + local state) | no network hop | limits are per instance, not global; rules duplicated |
| At the edge/gateway with a shared store | one place, global per key | gateway depends on the store |
| **Separate decision service + thin client** | rules and algorithms in one place; any caller can use it | one extra hop (~1 ms) |

Chosen: the third, with the client allowed to embed the same algorithms for local fallback (ADR 0003).

## Containers
| Container | Responsibility |
|---|---|
| ratelimit-service | Rule resolution, algorithm execution, headers, fallback, metrics |
| Redis (sharded) | Counter state, atomic scripts |
| Rule store | Rules (configuration first, PostgreSQL later) |

## Request path
gateway → ratelimit-service → Redis script → decision → gateway adds headers or answers 429. No other dependency is on the path.

## Quality attributes
| Attribute | Response |
|---|---|
| Latency | One Redis round trip, script is O(1) |
| Availability | Local fallback; per-rule fail-open or fail-closed |
| Correctness | Atomic scripts; single time source |
| Scalability | Shard by key hash; no cross-key operations |
