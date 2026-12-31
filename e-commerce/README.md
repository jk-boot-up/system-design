# E-commerce platform

A production-grade online store: scalable, modular and high-performance, built from independent services in Java, Go and Python
over PostgreSQL, Cassandra, Redis, OpenSearch, ClickHouse, MinIO, Kafka and RabbitMQ.

| Read | |
|---|---|
| [Status](STATUS.md) | Current progress: what is done, in progress and next |
| [Design plan](design/DESIGN-PLAN.md) · [Implementation plan](design/IMPLEMENTATION-PLAN.md) | Every design and implementation work item, with status |
| [Prerequisites](PREREQUISITES.md) | Tools, versions, machine resources, ports, and how to verify your setup |
| [Specification](design/SPEC.md) | Requirements, capacity estimates, architecture, flows, data, operations, patterns, languages |
| [Plan](design/PLAN.md) | Goals, technology, milestones, working agreements |
| [System design documents](design/README.md) | HLD, data flow, deployment, database, sequence, flow, state and class diagrams, API and event catalogues |
| [Interview guide](design/17-interview-guide.md) | How to answer "design an online store" in 45 minutes: questions, estimate, trade-offs, deep dives, mistakes |
| [Animated walkthrough](design/walkthrough/index.html) | The whole system in motion, with themes and narration |

## Layout

```
e-commerce/
├─ README.md                     this page
├─ PREREQUISITES.md              tools, versions, resources and ports for the whole system
├─ STATUS.md                     current progress
├─ design/                       WHOLE-SYSTEM DESIGN
│  ├─ README.md                  index of the design documents
│  ├─ SPEC.md, PLAN.md           specification and delivery plan
│  ├─ DESIGN-PLAN.md             every design deliverable with status
│  ├─ IMPLEMENTATION-PLAN.md     every implementation work item, definition of done, test strategy
│  ├─ 01-high-level-design.md … 16-storefront-ui.md
│  ├─ adr/                       architecture decision records
│  ├─ diagrams/                  SVG diagrams (light + dark); editable sources in diagrams/src
│  └─ walkthrough/               animated walkthrough of the whole system (themes + narration)
├─ services/                     IMPLEMENTATION: one standalone project per service, nothing shared
│  └─ <service>/
│     ├─ README.md               what it does; how to build, run and test it
│     ├─ PREREQUISITES.md        what this service alone needs
│     ├─ design/                 the service's own design
│     │  ├─ README.md            low-level design: API, events, data, classes, sequences, scaling, failure handling
│     │  ├─ diagrams/            its SVG diagrams and their sources
│     │  └─ walkthrough/         its animated walkthrough
│     ├─ contracts/              openapi.yaml, events it publishes, copies of events it consumes
│     ├─ source + build          Java: gradlew, settings.gradle.kts, build.gradle.kts, gradle/libs.versions.toml, src/
│     │                          Go: go.mod, cmd/, internal/      Python: pyproject.toml, src/, tests/
│     ├─ Dockerfile
│     └─ k8s/                    Kubernetes base: Deployment, Service, HPA, PDB, NetworkPolicy, ConfigMap
├─ web/
│  └─ storefront/                the web shop: React Router server rendering + backend-for-frontend (design/16)
├─ deploy/                       RUNNING THE WHOLE SYSTEM
│  ├─ compose/                   local stack (project name "e-commerce"): data stores, brokers, Keycloak, observability, services
│  ├─ k8s/overlays/              dev / staging / prod overlays composing every service's k8s base
│  ├─ observability/             traces, logs, SLOs, alerts, dashboards (ADR 0013)
│  └─ tools/dlq-replay/          list and replay events parked on a dead-letter topic (runbook 15.2)
├─ tests/                        WHOLE-SYSTEM TESTS
│  ├─ e2e/                       end-to-end journeys against the running stack
│  └─ performance/               Gatling simulations held to the p99 budgets, with a regression check
└─ tools/                        documentation pipeline (diagrams → SVG, Markdown → HTML), scoped to this folder
```

## Services

| Service | Language | Store | Project |
|---|---|---|---|
| api-gateway | Java 25 | Redis | [services/api-gateway](services/api-gateway/README.md) |
| catalog-service | Java 25 | PostgreSQL, MinIO | [services/catalog-service](services/catalog-service/README.md) |
| search-service | Java 25 | OpenSearch | [services/search-service](services/search-service/README.md) |
| cart-service | Java 25 | Redis | [services/cart-service](services/cart-service/README.md) |
| inventory-service | Java 25 | PostgreSQL | [services/inventory-service](services/inventory-service/README.md) |
| order-service | Java 25 | PostgreSQL | [services/order-service](services/order-service/README.md) |
| payment-service | Java 25 | PostgreSQL | [services/payment-service](services/payment-service/README.md) |
| review-service | Java 25 | Cassandra | [services/review-service](services/review-service/README.md) |
| recommendation-service | Python 3.12 | Redis | [services/recommendation-service](services/recommendation-service/README.md) |
| notification-service | Go 1.24 | RabbitMQ, Redis | [services/notification-service](services/notification-service/README.md) |
| analytics | ClickHouse SQL | ClickHouse | [services/analytics](services/analytics/README.md) |

The web shop is its own project, [web/storefront](web/storefront/README.md) (TypeScript, React Router 8 on Node 26, sessions in
`redis-session`), at `https://localhost:8443/` once the local stack is up.

## Build a service

Every service builds and tests on its own; nothing at this level builds them all.

```bash
cd services/order-service && ./gradlew build                     # Java
cd services/notification-service && go test ./...                # Go
cd services/recommendation-service && pip install -e '.[dev]' && pytest   # Python
```

## Documentation

Every Markdown file has an HTML counterpart with light, medium and dark themes. Diagrams are SVG images (light and dark) rendered
from the editable sources in each `design/diagrams/src` folder.

```bash
tools/docs.sh                 # extract new diagram sources, render changed diagrams, regenerate HTML
```

## Run everything locally

```bash
cd deploy/compose && docker compose up -d     # project name "e-commerce"; host ports 8080–8099 for services, see deploy/compose/README.md
```

## What runs on this computer and what does not

On a machine with 8 GB of memory and 8 cores, Docker usually gets about 4 GB. Memory figures are the sums of `mem_limit` in `compose.yaml`; each
profile is listed in the [local stack guide](deploy/compose/README.md#profiles).

| Part | 8 GB machine | Why, and what to do instead |
|---|---|---|
| Any one service with its tests | Yes | Its own build and Testcontainers; run one service at a time |
| Core: the checkout path and the storefront | Yes, with other programs closed | The limits add up to 5.7 GB, but the stack uses less than its limits and passes its end-to-end tests in 4 GB |
| Core + `async` | Yes, tightly | Adds about 0.9 GB of limits; the end-to-end tests run this way |
| `search`, `reviews` or `analytics` beside the whole core | No | OpenSearch, Cassandra and ClickHouse are limited to 1.5 GB each. Stop the checkout services first |
| The search load test | No | OpenSearch is killed for lack of memory in a 4 GB Docker machine; measured with 15 GB instead (p99 95 ms) |
| Everything at once (`all`) | No | 13.4 GB of limits; needs a machine with 16 GB |
| Kubernetes overlays | Checked, not run | Rendered and validated against a real API server; three zones of replicated stores do not fit one laptop |
| 25,000 reads and 500 orders a second | No | One laptop would be load generator, services and stores at once. The [capacity model](design/14-capacity-and-performance.md) gives the arithmetic |
