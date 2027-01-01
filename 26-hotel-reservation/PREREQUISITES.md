# Prerequisites

| Needed | For | Checked with |
|---|---|---|
| Docker with Compose, 2 GB free for its virtual machine | The stack and the container tests | `docker compose version` |
| Java 25 | Tests and the load test; the images bring their own | `java -version` |
| `bash`, `curl`, `python3` | `run.sh` and the smoke test | macOS bash 3.2 is enough |
| Ports 21632, 21679, 21681, 21682, 21690 free on `127.0.0.1` | The stack | |

Gradle 9.9.4 comes with the wrapper. The stack may use up to 1,376 MB. The images `postgres:18.7-alpine`, `redis:8.4.8-alpine`, `eclipse-temurin:25-jdk` and `eclipse-temurin:25-jre` are downloaded when they are missing.

To render the documents again: Node.js with `markdown-it` and Playwright, then `tools/docs.sh`.
