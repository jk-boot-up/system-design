# URL shortener

A production-grade URL shortening service: create short links, redirect at very high read rates with low latency, expire and
delete links, and count clicks. Java 25 and Spring Boot 4.2 over PostgreSQL 19, Redis 8 and Kafka 4.1.

| Read | |
|---|---|
| [Status](STATUS.md) | What is done, in progress and next |
| [Design plan](design/DESIGN-PLAN.md) · [Implementation plan](design/IMPLEMENTATION-PLAN.md) | Every work item, with status |
| [Prerequisites](PREREQUISITES.md) | Tools, versions, ports |
| [Specification](design/SPEC.md) | Requirements, capacity, architecture, flows, data, failure modes |
| [System design documents](design/README.md) | High-level design, database, API catalogue, capacity, ADRs |

## Layout

```
01-url-shortener/
├─ design/            whole-system design (spec, plans, numbered documents, adr/)
├─ services/
│  ├─ url-service/        write path: create, get, delete links; key allocation
│  ├─ redirect-service/   read path: cache-first redirect; publishes click events
│  └─ click-analytics/    Kafka consumer; daily click counts; stats API
├─ deploy/
│  ├─ compose/        local stack (project "url-shortener")
│  └─ k8s/            base per service + dev/prod overlays
└─ tests/
   ├─ e2e/smoke.sh                    create → redirect → clicks counted → delete → gone
   └─ performance/RedirectLoadTest.java
```

## Services

| Service | Port | Store | Project |
|---|---|---|---|
| url-service | 19080 | PostgreSQL (`urlshortener`) | [services/url-service](services/url-service/README.md) |
| redirect-service | 19081 | Redis, PostgreSQL read-only | [services/redirect-service](services/redirect-service/README.md) |
| click-analytics | 19082 | Kafka, PostgreSQL (`clicks`) | [services/click-analytics](services/click-analytics/README.md) |

## Run it

```
cd deploy/compose && docker compose up -d --build       # Postgres, Redis, Kafka and the three services
bash ../../tests/e2e/smoke.sh                            # the whole journey
```

Same independence rules as every system in this repository: package `com.jkbootup.urlshortener.*`, compose project
`url-shortener`, namespaces `url-shortener-*`, workflows `url-shortener-<project>.yml`, host ports 19000–19099.
