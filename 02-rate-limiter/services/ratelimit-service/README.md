# ratelimit-service

Java 25 · Spring Boot 4.2 · Redis 8 (Lua). Decides whether a key may proceed under a rule.

## What exists

| Part | Notes |
|---|---|
| `Rule` | `limit` per `period`; token bucket also has `burst` (capacity, at least 1) |
| `InMemoryRateLimiter` | Reference implementation and local fallback; state changes inside `ConcurrentHashMap.compute` |
| `RedisRateLimiter` + `lua/*.lua` | One atomic script per decision; time from Redis `TIME` |
| Exact arithmetic | The token bucket stores tokens × period as integers, so the Lua scripts and the Java reference cannot disagree through rounding |

`RateLimiterConformance` is one behaviour specification (bursts, refill, weighted cost, denied requests take nothing, independent
keys and rules, backwards clock, window weighting, 200 parallel callers). It runs against both implementations.

Still to build: the decision API with `RateLimit`/`Retry-After` headers and 429, rules from configuration, circuit breaker and
fail-open/closed policy (see [IMPLEMENTATION-PLAN](../../design/IMPLEMENTATION-PLAN.md) I3–I6).

## Build and test

```
./gradlew test                       # in-memory conformance tests
./gradlew test -PwithContainers      # adds the same suite against Redis (Docker)
```
