# Prerequisites

| Needed for | What |
|---|---|
| Everything | Docker with Compose, about 1.5 GB of free memory in its virtual machine |
| `./run.sh test` and `./run.sh load` | a Java 25 development kit; Gradle comes with the wrapper |
| Smoke test and demo | `bash` (3.2 of macOS is enough) and `curl` |
| Rendering the documents again | Node.js and Python 3 |

Images: `postgres:18.7-alpine`, `redis:8.4.8-alpine`, `eclipse-temurin:25-jdk` and `25-jre`. Ports on `127.0.0.1`: 21132 PostgreSQL, 21178 and 21179 Redis, 21181 and 21182 the service.

Settings of the service, all by environment variable:

| Variable | Default | Meaning |
|---|---|---|
| `LEADERBOARD_TOKEN_SECRET` | none, required | at least 32 characters |
| `DB_URL`, `DB_USER`, `DB_PASSWORD`, `DB_POOL` | local stack, pool 12 | PostgreSQL |
| `REDIS_NODES` | `localhost:21178,localhost:21179` | the order matters: shard i lives on node i modulo their number |
| `LEADERBOARD_SHARDS` | 4 | see the runbook before changing it |
| `LEADERBOARD_STORE` | `redis` | `memory` uses the skip list in the process; one node only |
| `LEADERBOARD_DEV_TOKENS` | `false` | `true` opens `/dev/token`; never in production |
| `LEADERBOARD_ADMINS` | `admin` | ids of moderators, separated by commas |
| `LOG_FORMAT` | text | `ecs` for JSON |
