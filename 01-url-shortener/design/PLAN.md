# Plan

## Goals
* A working, tested URL shortener whose design is documented to the same depth as the e-commerce platform.
* Teach: ID generation, key-value storage, read-heavy caching, estimation.

## Non-goals
Accounts, billing, QR codes, custom domains.

## Milestones
| # | Milestone | Status |
|---|---|---|
| M1 | SPEC, high-level design, database design, API catalogue, ADRs | ✅ |
| M2 | url-service core: Base62, scrambler, block allocator (tested) | ✅ |
| M3 | url-service API + PostgreSQL + Testcontainers tests | ✅ |
| M4 | redirect-service with Redis cache-aside, negative and tombstone entries | ✅ |
| M5 | Click events, click aggregation | ✅ |
| M6 | Compose stack, k8s, CI, load test (redirect p99 budget) | ✅ (20k/s and CI runs outstanding) |
| M7 | Remaining design documents and walkthrough | ⏳ |

## Principles
Same as e-commerce: services are independent, nothing shared, docs match code, every behaviour tested.

## Risks
| Risk | Mitigation |
|---|---|
| Cache stampede on a viral link | Per-key coalescing, in-process short cache |
| Key guessing | Scrambler; secret rotation is not needed because keys are not secrets, only unlisted |
| Open-redirect abuse / phishing | Deny-list, rate limit, report endpoint |
