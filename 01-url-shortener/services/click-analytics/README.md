# click-analytics

Consumes click events from Kafka (`url-shortener.clicks`), folds each batch into per-link, per-day counts and serves them.

Java 25 · Spring Boot 4.2 · Kafka 4.1 · PostgreSQL 19 (Flyway).

* **At-least-once, batch:** offsets are committed after the batch is stored; a crash in between recounts one batch (a slight overcount, accepted).
* **Poison-pill safe:** a malformed or invalid event is skipped and counted (`clicks.skipped`), never retried forever.
* **API:** `GET /api/v1/links/{key}/stats?days=30` → `{key, total, days, daily:[{day, clicks}]}` ([catalogue](../../design/09-api-catalogue.md)).
* Why PostgreSQL and not ClickHouse: [ADR 0007](../../design/adr/0007-click-aggregates-in-postgresql.md).

```
./gradlew test                       # unit tests
./gradlew test -PwithContainers      # adds Kafka + PostgreSQL integration tests (Docker)
```
