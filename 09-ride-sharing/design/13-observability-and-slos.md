# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| ride request accepted (202) | 99.9 % |
| request-to-first-offer p99 | < 1 s |
| nearest-driver query p99 | < 50 ms at 1 M drivers (design target, not measured) |
| a driver on two active trips | never (index-enforced) |
| offers not answered because of a lost sweeper | 0 (any node sweeps) |
**Signals now:** `http_server_requests_seconds` by route, JVM, Hikari, Redis client. **Not yet exported (first additions):** match rate and time-to-match, offers made/declined/expired, NO_DRIVERS rate, candidates tried per request, location writes per second, index size, surge level per cell, sweeper lag.
| Alert | Condition | Severity |
|---|---|---|
| NoDriversRate | > 20 % of requests for 10 min | ticket (supply or index problem) |
| RedisDown | geo errors | page (no matching) |
| OffersStuck | OFFERED rows past `offer_expires_at` for > 10 s | page (sweepers dead) |
| ErrorRate | 5xx > 0.5 % for 5 min | page |
