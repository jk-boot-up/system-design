# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| accept availability | 99.9 % (API 5xx excluded when the database is down only if declared maintenance) |
| accept latency p99 | < 200 ms |
| time from accept to SENT for a due NORMAL delivery (p99) | < 30 s while providers are healthy |
| CRITICAL accept-to-send p99 | < 10 s |
| deliveries ending DEAD | < 0.1 % |
| duplicate sends | < 0.01 % (only from worker crashes between provider success and `SENT`) |
**Signals now:** `notify_deliveries_total{channel,result}` (sent, failed, retry, dead), `http_server_requests_seconds`, JVM/Hikari. **Queue depth and age** (count of due PENDING rows, oldest `next_attempt_at`) are not exported yet: until they are, read them with SQL (`SELECT count(*), min(next_attempt_at) FROM deliveries WHERE status IN ('PENDING','SENDING') AND next_attempt_at <= now()`); a gauge for both is the first observability addition.
| Alert | Condition | Severity |
|---|---|---|
| QueueAge | oldest due delivery older than 2 min | page |
| DeadRate | `dead` ÷ all results > 1 % for 10 min | page |
| RetryRate | `retry` ÷ all > 20 % for 10 min | ticket (a provider is degraded) |
| StuckSending | `SENDING` rows past `locked_until` for > 5 min | ticket (dispatchers dead) |
| DatabaseDown | readiness failing | page |
