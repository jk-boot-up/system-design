# redirect-service

Read path of the URL shortener: `GET /{key}` → `301`/`302` redirect, `404` or `410`.

Java 25 (virtual threads) · Spring Boot 4.2 · Redis · PostgreSQL 19 (read-only connection) · Caffeine.

## How a key is resolved

```
in-process (5 s, one load per key at a time) → Redis (one MGET: tombstone, link, negative) → PostgreSQL read replica
```
* A Redis failure is a cache miss, never a request failure (counted as `redirect.resolve{source="redis_error"}`).
* Unknown keys are remembered for 60 s; malformed keys (not 3–32 of `A-Za-z0-9_-`) are rejected without touching Redis or the database.
* A tombstone written by url-service beats any cached link; expiry is checked at serve time so a cached link never outlives its `expiresAt`.
* The service never writes to the `links` table and never runs migrations (the schema belongs to url-service; this service uses a read-only role and `read-only` connections).

Configuration: `DB_URL`, `DB_USER`, `DB_PASSWORD`, `REDIS_HOST`, `REDIS_PORT`, and `redirect.*` in `application.yml`.

## Build and test

```
./gradlew test                       # unit tests
./gradlew test -PwithContainers      # adds PostgreSQL + Redis integration tests (Docker)
```
`src/test/resources/links-contract.sql` is a copy of url-service's table; keep it in step with that migration.
