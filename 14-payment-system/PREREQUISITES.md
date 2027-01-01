# Prerequisites

| Tool | Version | For |
|---|---|---|
| Docker with Compose | 4 GB and 4 processors for its machine; the stack is limited to 1.9 GB | `up`, `demo`, container tests |
| JDK | 25 | Tests and the load test. Gradle 9.9.4 comes with the wrapper |
| Bash and curl | macOS bash 3.2 is enough | `run.sh`, smoke test |
| Node.js and Playwright | Optional | The browser check of the shop, and rebuilding the documents with `tools/docs.sh` |

The first build downloads about 1 GB of images and libraries. Ports 20432, 20480, 20481, 20482, 20490 and 20492 must be free.

## Settings of the payment service

| Variable | Meaning | Default |
|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD`, `DB_POOL` | PostgreSQL | local stack, 10 connections |
| `PAYMENT_OPERATOR_KEY` | Operator key, 24 characters at least | none: the start fails |
| `PROVIDER_URL`, `PROVIDER_API_KEY` | The provider | key: none, the start fails |
| `WEBHOOK_SECRETS` | One or more, separated by commas, 16 characters at least | none: the start fails |
| `PROVIDER_TIMEOUT`, `PROVIDER_MAX_CONCURRENT` | Limit of one call, open calls for each node | 2 s, 64 |
| `RECOVERY_FIRST_ATTEMPT`, `RECOVERY_BASE`, `RECOVERY_CAP`, `RECOVERY_MAX_ATTEMPTS` | When and how often we ask again | 5 s, 2 s, 10 min, 12 |
| `KAFKA_SERVERS` | Kafka | local stack |
| `RECONCILIATION_GRACE` | End of the day that is not expected in the report yet | 1 h |
| `RECOVERY_ENABLED`, `OUTBOX_ENABLED` | Switch the background work off on a node | true |
| `LOG_FORMAT` | `ecs` for JSON logs, empty for text | ecs |
