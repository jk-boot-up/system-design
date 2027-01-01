# Prerequisites

| Needed | For | Check |
|---|---|---|
| Docker with Compose v2, about 1.5 GB free for containers | The stack, container tests | `docker compose version` |
| JDK 25 | Tests, load test (Gradle 9.9.4 comes with the wrapper) | `java -version` |
| curl and Python 3 | `run.sh demo`, smoke test | `python3 --version` |
| Free ports 22132, 22179, 22181–22183 | The stack | – |

Works with the bash 3.2 of macOS. Node.js is needed only to build the documents again: `tools/docs.sh`.

The images are `postgres:18.7-alpine`, `redis:8.4.8-alpine`, `eclipse-temurin:25-jdk` (build) and `eclipse-temurin:25-jre`.

Without Docker you can still run the unit tests: `cd services/auction-service && ./gradlew test`.
