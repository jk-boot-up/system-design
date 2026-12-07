# Rate limiter

A distributed rate-limiting service: decide, in well under a millisecond of server time, whether a request identified by a key
(client, API key, IP, user, route) may proceed, and tell the caller how long to wait if not. Built in Java 25 over Redis with
atomic Lua scripts, with a local in-memory fallback.

| Read | |
|---|---|
| [Status](STATUS.md) | What is done, in progress and next |
| [Prerequisites](PREREQUISITES.md) | Tools, versions, ports |
| [Specification](design/SPEC.md) | Requirements, capacity, algorithms, architecture, failure modes |
| [Design plan](design/DESIGN-PLAN.md) · [Implementation plan](design/IMPLEMENTATION-PLAN.md) | Work items with status |
| [System design documents](design/README.md) | High-level design, data design, API catalogue, ADRs |

## Layout

```
02-rate-limiter/
├─ design/            whole-system design (spec, plans, numbered documents, adr/)
├─ services/
│  └─ ratelimit-service/   algorithms, Redis scripts, decision API
├─ deploy/ tests/ tools/   planned
```

## Services

| Service | Language | Store | Project |
|---|---|---|---|
| ratelimit-service | Java 25, Spring Boot 4.2 | Redis | [services/ratelimit-service](services/ratelimit-service/README.md) |

Same independence rules as every system in this repository: package `com.jkbootup.ratelimiter.*`, compose project `rate-limiter`,
namespaces `rate-limiter-*`, workflows `rate-limiter-<project>.yml`, host ports 19100–19199.
