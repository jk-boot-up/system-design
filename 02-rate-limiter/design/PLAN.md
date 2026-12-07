# Plan

## Goals
Two correct, tested algorithms with identical behaviour in memory and in Redis; a decision API with standard headers; a documented
failure policy. Teach: token bucket, sliding window, distributed counters.

## Non-goals
Billing-grade metering, global exact multi-region limits.

## Milestones
| # | Milestone | Status |
|---|---|---|
| M1 | SPEC, HLD, data design, API catalogue, ADRs | ✅ |
| M2 | In-memory algorithms with fake-clock tests | ✅ |
| M3 | Redis Lua scripts, conformance tests against the in-memory reference | ✅ |
| M4 | Decision API, rules, failure policy, circuit breaker, metrics | ✅ |
| M5 | Compose, k8s, CI, load test | ✅ (k8s, CI not executed here) |
