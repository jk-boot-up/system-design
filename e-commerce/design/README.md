# Design documents

Plans and progress: [design plan](DESIGN-PLAN.md) · [implementation plan](IMPLEMENTATION-PLAN.md) · [video plan](VIDEO-PLAN.md) · [status](../STATUS.md)

The detailed design of the e-commerce platform. Start with the [specification](SPEC.md) for requirements and the reasons behind
the design, then read these documents in order.

| # | Document | What it contains |
|---|---|---|
| 1 | [High-level design](01-high-level-design.md) | System context, containers, layers, request and event paths, technology map |
| 2 | [Data-flow diagrams](02-data-flow-diagrams.md) | DFD level 0, level 1 and level 2 for checkout; data stores; trust boundaries |
| 3 | [Deployment design](03-deployment.md) | Kubernetes topology across zones, networking, CI/CD pipeline, environments, local stack |
| 4 | [Database design](04-database-design.md) | ER diagrams, tables, indexes, partitioning, Cassandra tables, Redis keys, OpenSearch mapping, retention |
| 5 | [Sequence diagrams](05-sequence-diagrams.md) | Checkout (happy path and every failure), cancellation, outbox relay, idempotent consumer, sign-in, uploads, search indexing, reviews |
| 6 | [Flow diagrams](06-flow-diagrams.md) | Checkout decisions, saga recovery, reservation expiry, rate limiting, consumer retry and dead letters, cache-aside |
| 7 | [State diagrams](07-state-diagrams.md) | Order, saga step, payment and reservation state machines |
| 8 | [Class and UML diagrams](08-class-diagrams.md) | Domain models, ports and adapters, component and package diagrams |
| 9 | [API catalogue](09-api-catalogue.md) | Every public and internal endpoint with request and response shapes |
| 10 | [Event catalogue](10-event-catalogue.md) | Every event, topic, key, producer, consumer and payload |
| 11 | [System, module and service diagrams](11-system-module-service-diagrams.md) | The system as built, the service-interaction map, modules inside a service, communication diagrams of checkout, indexing and cancellation |
| 12 | [Security design](12-security-design.md) | Trust boundaries, STRIDE per boundary, sign-in and sessions, authorisation, secrets, data protection, supply chain, gaps |
| 13 | [Observability and SLOs](13-observability-and-slos.md) | Signals and pipeline, one trace across the outbox, SLIs and SLOs, burn-rate and cause alerts, dashboards, sampling |
| 14 | [Capacity and performance model](14-capacity-and-performance.md) | Load at 1× and 10×, per-service, connection and partition budgets, storage growth, load-test plan and results |
| 15 | [Runbooks](15-runbooks.md) | Outbox backlog, DLQ replay, stuck sagas, hot SKU, database failover, Kafka broker loss, cache stampede |
| 16 | [Storefront UI](16-storefront-ui.md) | What the industry uses, ranked stack choice with reasons, BFF security, pages, checkout, deployment, testing |
| 17 | [Interview guide](17-interview-guide.md) | Questions to ask, a 45-minute plan, the estimate, the central trade-off, deep dives with answers, common mistakes |
| 11 | Low-level design per service | Each service keeps its own design in `services/<service>/design/README.md` (links below) |
| 12 | [Architecture decision records](adr/) | One record per significant decision |

## Microservices

| Service | Language | Port | Store | Low-level design |
|---|---|---|---|---|
| api-gateway | Java 25 | 8080 | Redis | [api-gateway](../services/api-gateway/design/README.md) |
| catalog-service | Java 25 | 8081 | PostgreSQL, MinIO | [catalog-service](../services/catalog-service/design/README.md) |
| search-service | Java 25 | 8082 | OpenSearch | [search-service](../services/search-service/design/README.md) |
| cart-service | Java 25 | 8083 | Redis | [cart-service](../services/cart-service/design/README.md) |
| inventory-service | Java 25 | 8084 | PostgreSQL | [inventory-service](../services/inventory-service/design/README.md) |
| order-service | Java 25 | 8085 | PostgreSQL | [order-service](../services/order-service/design/README.md) |
| payment-service | Java 25 | 8086 | PostgreSQL | [payment-service](../services/payment-service/design/README.md) |
| review-service | Java 25 | 8087 | Cassandra | [review-service](../services/review-service/design/README.md) |
| recommendation-service | Python 3.12 | 8089 | Redis | [recommendation-service](../services/recommendation-service/design/README.md) |
| notification-service | Go 1.27 | 8088 | RabbitMQ, Redis | [notification-service](../services/notification-service/design/README.md) |
| analytics | ClickHouse SQL | 8123 | ClickHouse | [analytics](../services/analytics/design/README.md) |

All diagrams are written in [Mermaid](https://mermaid.js.org), which GitHub renders in place. The animated walkthroughs of the same
flows are in [`design/walkthrough`](walkthrough/index.html); each service has its own walkthrough in `services/<service>/design/walkthrough/`.
