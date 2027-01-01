# Prerequisites

| Tool | Version | For |
|---|---|---|
| Docker with Compose | 24 or newer, 2 GB free for it | the stack, tests with containers |
| Node.js | 22 or newer (it brings a WebSocket client) | demo, load test, tests of the JavaScript half |
| JDK | 25 | building and testing outside Docker; Gradle comes with the wrapper |
| Playwright with Chromium | any recent | only `tests/e2e/browser.cjs`: `NODE_PATH=<folder with node_modules> node tests/e2e/browser.cjs` |

Ports 21310, 21311 (servers), 21332 (PostgreSQL) and 21379 (Redis) must be free. They are open to this computer only.

## Settings of the service

| Variable | Meaning | Default |
|---|---|---|
| `EDITOR_TOKEN_SECRET` | Signs tokens, at least 32 characters | none; the service does not start without it |
| `EDITOR_DEV_TOKENS` | Hands out tokens for any name | `false` |
| `EDITOR_NODE` | Name of the server, different for each | made up at the start |
| `EDITOR_PUBLIC_URLS` | Addresses of all servers when there is no load balancer | empty |
| `EDITOR_ALLOWED_ORIGINS` | Pages that may open a connection besides our own | empty |
| `EDITOR_SNAPSHOT_EVERY` | Updates between two snapshots | 500 |
| `EDITOR_OBSERVE_EVERY` | How often the database is asked for news | `2s` |
| `DB_URL`, `DB_USER`, `DB_PASSWORD`, `DB_POOL` | PostgreSQL | local stack, 10 connections |
| `REDIS_HOST`, `REDIS_PORT` | Redis | local stack |

## Recording the sessions anew

`WRITE_TRACES=true ./gradlew test --tests '*TraceTest'` writes the recorded sessions that both halves of the algorithm must read in the same way. Do this only when the format changes on purpose.
