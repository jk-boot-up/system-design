# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| seats sold twice or held for two buyers | 0 (invariant; reconcile with SQL) |
| hold latency p99 (normal load / on-sale peak) | < 100 ms / < 500 ms |
| confirm latency excluding the provider | < 100 ms |
| charged hold without a booking or refund after 5 min | 0 |
| availability | 99.9 % |
**Signals now:** `http_server_requests_seconds`, JVM, Hikari (pool wait time is the early warning on an on-sale). **Not yet exported (first additions):** holds created/conflicted/expired per second, confirms by outcome, refunds, waiting-room queue length and admitted rate, lock wait time, sweeper work.
| Alert | Condition | Severity |
|---|---|---|
| PoolSaturation | Hikari pending > 0 for 1 min | page (database is the limit) |
| ConflictRate | hold 409 ratio unusually high with seats still AVAILABLE | ticket (bug or abuse) |
| StuckPaying | holds PAYING past expiry + 5 min | page (reconcile charges) |
| RefundSpike | refunds > 1 % of confirms | ticket (slow provider) |
| RedisDown | waiting-room errors | page for waiting-room events |
Invariant check (run periodically): `SELECT seat_id FROM bookings_seats GROUP BY 1 HAVING count(*) > 1` must be empty (the unique constraints make it so; the query proves it).
