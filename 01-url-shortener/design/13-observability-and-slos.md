# 13 Observability and SLOs
**SLIs and objectives**
| Service | SLI | Objective |
|---|---|---|
| redirect | share of redirects answered correctly (2xx/3xx/404/410, not 5xx) | 99.99 % per month |
| redirect | latency p99 at the service | < 50 ms |
| create | availability / p99 | 99.9 % / < 200 ms |
| clicks | events stored ÷ events redirected | ≥ 99 % (a bounded loss is accepted, N6) |
| clicks | age of the oldest unconsumed event | < 5 min |
**Signals available now** (Prometheus at `/actuator/prometheus`): `http_server_requests_seconds` (rate, errors, latency by route), `redirect.resolve{source}` with `redis` (L2 hit), `db` (found), `db_miss` (unknown key), `redis_error`; hits in the in-process L1 are not counted, so the cache hit ratio is 1 − (`db` + `db_miss`) ÷ requests. `redirect.clicks{outcome}` (sent or dropped, by reason), `clicks.stored` / `clicks.skipped`, JVM and Hikari pool metrics.
**Alerts**
| Alert | Condition | Severity |
|---|---|---|
| RedirectErrorBudgetBurn | 5xx ratio above 14.4 × budget for 5 min (fast) or 6 × for 30 min (slow) | page |
| RedirectLatency | p99 > 50 ms for 10 min | page |
| CacheHitRatioLow | 1 − (db + db_miss) ÷ requests < 90 % for 15 min | ticket (database load rising) |
| ClickDropRate | dropped share of `redirect.clicks` > 1 % for 10 min | ticket |
| ClickLag | consumer lag > 5 min | ticket |
Logs carry the trace id; the key is logged, the target URL is not at info level.
