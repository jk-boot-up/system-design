# 13 Observability and SLOs
| SLI | Objective |
|---|---|
| decision availability (non-5xx; a 429 is a correct answer) | 99.99 % |
| decision latency p99 inside the cluster | < 5 ms (SPEC N1); alert at 20 ms |
| share of decisions answered by the shared store (not fallback) | ≥ 99.9 % |
| correctness under concurrency | never more than the burst allowed per key (verified by the conformance suite, not by a metric) |
**Signals now:** `ratelimit_decisions_total{rule,outcome}`; `ratelimit_breaker_open`; `http_server_requests_seconds`; JVM metrics; Lettuce/Redis client metrics where enabled.
| Alert | Condition | Severity |
|---|---|---|
| BreakerOpen | `ratelimit_breaker_open == 1` for 1 min | page (limits are approximate) |
| FallbackShare | fallback outcomes > 1 % of decisions for 5 min | page |
| RefusedLogin | `refused` > 0 on a fail-closed rule for 2 min | page (users cannot log in) |
| DenyRatioSpike | denied ÷ total on one rule triples vs the previous hour | ticket (attack, or a rule is too tight) |
| LatencyHigh | p99 > 20 ms for 10 min | ticket |
