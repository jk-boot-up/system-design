# Implementation plan
✅ done · 🔄 in progress · ⏳ planned

| # | Work item | Definition of done | Status |
|---|---|---|---|
| I1 | In-memory token bucket and sliding-window counter | deterministic fake-clock tests | ✅ |
| I2 | Redis Lua scripts + `RedisRateLimiter` | same test suite passes on both implementations | ✅ |
| I3 | Decision API with RateLimit headers and 429 | MockMvc + Testcontainers tests | ✅ |
| I4 | Rules from configuration with validation (fail at startup) | unit tests | ✅ (hot reload from PostgreSQL: later) |
| I5 | Circuit breaker, local fallback, fail-open/closed | unit tests + chaos test (Redis frozen) | ✅ |
| I6 | Dockerfile, compose, k8s base and overlays, CI, load test | compose stack builds and answers; load test within the 5 ms budget at 4 concurrent (see 14) | ✅ (k8s and CI files written, not run) |
