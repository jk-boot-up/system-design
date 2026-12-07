# 10 Event and message catalogue
No broker: nodes talk over HTTP. The messages of the protocol:
| Message | Path | From → to | Body | Notes |
|---|---|---|---|---|
| client put/get/delete | `PUT/GET/DELETE /api/v1/kv/{key}` | paste-service → any node | value, `ttl`, `context` for writes | `context` = opaque vector clock from an earlier read |
| replica write | `PUT /internal/v1/kv/{key}` | coordinator → replica | `Versioned` (clock, value, expiry, tombstone) | token header; idempotent: applying the same version twice changes nothing |
| replica read | `GET /internal/v1/kv/{key}` | coordinator → replica | – | returns the local versions |
| hint | `POST /internal/v1/hints` | coordinator → stand-in | target node + the write | bounded queue (100 000) |
| hint delivery | `PUT /internal/v1/kv/{key}` | stand-in → target | as above | every 2 s, until acknowledged |
| Metrics | Prometheus | – | `kv_keys`, `kv_hints_pending`, `kv_hints_delivered_total`, `kv_expired_purged_total` | |
Ordering: none assumed; vector clocks decide. Every replica message is idempotent and commutative, which is what makes retries and out-of-order hints safe.
