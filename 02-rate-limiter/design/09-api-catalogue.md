# 09 API catalogue

## Conventions
* JSON over HTTP, versioned path `/api/v1`. Errors are **RFC 9457 `application/problem+json`** with a stable `code`.
* **The HTTP status carries the decision**: `200` allowed, `429` denied. Gateways and plain HTTP clients need no body parsing.
* Unknown JSON properties are rejected (`INVALID_REQUEST`).

## ratelimit-service (`:19180` locally, `:80` in the cluster)

### `POST /api/v1/decisions`
Request: `{"rule":"api","key":"203.0.113.9","cost":1}` — `cost` optional (default 1).

| Status | Meaning | Body |
|---|---|---|
| 200 | Allowed; the units were taken | `{"allowed":true,"limit":100,"remaining":199,"retryAfterMs":0,"resetAfterMs":5,"degraded":false}` |
| 429 | Denied; nothing was taken | problem+json `code: RATE_LIMITED` + `retryAfterMs`, `limit`, `remaining`, `degraded` |
| 400 | `INVALID_REQUEST`, `UNKNOWN_RULE`, `INVALID_KEY`, `INVALID_COST` | problem+json |
| 503 | `STORE_UNAVAILABLE`: the store is down and the rule is fail-closed | problem+json, `Retry-After: 5` |

`degraded: true` means the answer came from the per-instance local fallback (the shared store could not answer in time).

**Keys**: 1–256 printable ASCII characters except `{` and `}` (braces are Redis hash-tag syntax). Hash identifiers that are personal
data or not ASCII before sending. **Cost**: 1 to the rule's maximum (burst for a token bucket, limit for a sliding window).

### Response headers (on 200 and 429)
Both families are sent. The structured fields follow the IETF HTTPAPI `RateLimit` header drafts; the three plain headers are what
most clients and gateways read today.

| Header | Example | Meaning |
|---|---|---|
| `RateLimit-Policy` | `"api";q=100;w=1` | rule, quota, window in seconds |
| `RateLimit` | `"api";r=199;t=1` | remaining units, seconds until fully restored |
| `RateLimit-Limit` / `-Remaining` / `-Reset` | `100` / `199` / `1` | the same, as plain integers |
| `Retry-After` (429 only) | `1` | seconds to wait, rounded up, at least 1 |
| `Cache-Control` | `no-store` | decisions are never cached |

### Operations
`GET /actuator/health` (readiness ignores Redis on purpose: a store outage degrades decisions, it does not remove pods),
`GET /actuator/prometheus`: `ratelimit_decisions_total{rule,outcome}` with outcomes `allowed`, `denied`, `fallback_allowed`,
`fallback_denied`, `refused`; `ratelimit_breaker_open`.

## Rules (configuration)
`ratelimit.rules[]`: `id` (`[a-z0-9][a-z0-9._-]{0,63}`), `algorithm` (`TOKEN_BUCKET`|`SLIDING_WINDOW`), `limit`, `period`, `burst`
(token bucket, default = limit), `failure-policy` (`OPEN` default | `CLOSED`). An invalid or duplicate rule stops the service from
starting; a half-applied rule set never runs.
