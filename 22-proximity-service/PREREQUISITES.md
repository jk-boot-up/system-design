# Prerequisites

| Tool | Version | For |
|---|---|---|
| Docker with Compose | any recent; 4 GB for its virtual machine | the stack and the tests on real stores |
| Java (JDK) | 25 | building outside Docker, the load test and the two phones of the demo |
| curl, Python 3 | any | `run.sh`, the smoke test, the document tools |
| Node.js | 20 or later | only to render the documents and check the animation |
| kubectl | 1.30 or later | only to render the Kubernetes files |

Gradle comes with the wrapper (9.9.4). Images: `imresamu/postgis:18-3.6.1-alpine3.23` (PostgreSQL 18 with PostGIS 3.6, also for ARM processors),
`postgres:18.7-alpine` (tests only), `redis:8.4.8-alpine`, `eclipse-temurin:25`.

Ports, all on 127.0.0.1: places 21200 and 21201, friends 21210 and 21211, PostgreSQL 21232, Redis 21279.
The stack may use 1.8 GB of memory at most. Free that much before `./run.sh up`.
