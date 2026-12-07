# Notification system

Accepts "notify this user" requests and delivers them over email, SMS and push: idempotent API, per-user preferences (channel
switches, opt-outs, quiet hours in the user's time zone, rate limit), templates, a PostgreSQL-backed queue (transactional outbox, `SKIP LOCKED`),
retries with exponential backoff and full jitter, provider failover, a dead-letter state with operator retry. Java 25, Spring Boot 4.2, PostgreSQL 19.

| Read | |
|---|---|
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | Done/open, tools |
| [Specification](design/SPEC.md) · [Design documents](design/README.md) | Requirements, flows, ADRs |

```
05-notification-system/
├─ design/
├─ services/notification-service/   API + dispatcher in one service (the dispatcher can be switched off to run API-only pods)
├─ deploy/compose                   PostgreSQL + service (project "notifications")
├─ deploy/k8s                       Deployment, overlays, network policy
└─ tests/e2e/smoke.sh
```
```
cd deploy/compose && docker compose up -d --build && bash ../../tests/e2e/smoke.sh
```
Host ports 19500–19599: PostgreSQL 19532, service 19580. Providers are **simulated** (they log); real ones plug into `ChannelProvider`.
