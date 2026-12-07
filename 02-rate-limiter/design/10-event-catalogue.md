# 10 Event and message catalogue
This service is request/response; it publishes no events. What crosses its boundaries:
| Name | Medium | Shape | Notes |
|---|---|---|---|
| Decision request | HTTP `POST /api/v1/decisions` | `{rule, key, cost?}` | key: 1–256 printable ASCII without `{` `}` |
| Decision answer | HTTP 200 / 429 / 503 | `{allowed, limit, remaining, retryAfterMs, resetAfterMs, degraded}` + `RateLimit-*` headers | the status carries the decision |
| Redis hash `rl:{key}:rule` | Redis | bucket: `s` (tokens × period, exact integers), `ts` · window: `w` (window index), `c` (current), `p` (previous) | written only by the Lua scripts; TTL set in the script |
| Metrics | Prometheus | `ratelimit_decisions_total{rule,outcome}`, `ratelimit_breaker_open` | outcomes: allowed, denied, fallback_allowed, fallback_denied, refused |
If decision logs were published (for abuse analytics) they would go to a topic keyed by `key`; not built.
