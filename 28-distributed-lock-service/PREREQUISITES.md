# Prerequisites

| Tool | Version | For |
|---|---|---|
| Docker with Compose | 2.24 or newer, 2 GB of free memory for containers | `./run.sh up`, container tests |
| JDK | 25 | `./gradlew test` outside Docker. Gradle 9.9.4 comes with the wrapper |
| bash, curl | any; bash 3.2 of macOS is enough | `run.sh`, smoke test |
| Python 3, Node.js | 3.10, 20 | Only to render the documents again, and Python for one time measurement in the demo |
| kubectl | 1.30 | Only to render the Kubernetes files |

Images that are pulled: `eclipse-temurin:25-jdk` and `25-jre`, `postgres:18.7-alpine`, and for the comparison `redis:8.4.8-alpine`.

Host ports, all on 127.0.0.1: 21801 to 21805 (lock nodes) and 21832 (PostgreSQL).

A lock node needs four settings and does not start without them: `LOCKS_NODE_ID`, `LOCKS_PEERS`, `LOCKS_PEER_SECRET` (32 characters or more) and `LOCKS_CLIENT_TOKENS`
(`name:token:prefix`, separated by commas). `deploy/compose/compose.yaml` shows them with values for local use.
