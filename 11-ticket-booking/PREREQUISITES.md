# Prerequisites
JDK 25 · Spring Boot 4.2 · PostgreSQL 19 and Redis 8 (Testcontainers for tests) · Gradle 9.9 (wrapper) · Docker. Integration tests: `./gradlew test -PwithContainers`.
Required setting: `TICKETS_TOKEN_SECRET` (32+ characters, no default). `TICKETS_ADMIN_USERS` (default `admin`) lists who may create events. End to end: `docker compose -f deploy/compose/compose.yaml up -d --build`, then `bash tests/e2e/smoke.sh`.
