# Prerequisites
JDK 25 · Spring Boot 4.2 · PostgreSQL 19 (Testcontainers for tests) · Gradle 9.9 (wrapper) · Docker. Integration tests: `./gradlew test -PwithContainers`.
Required setting: `TYPEAHEAD_TOKEN_SECRET` (32+ characters, no default); `TYPEAHEAD_ADMIN_USERS` (default `admin`). End to end: `docker compose -f deploy/compose/compose.yaml up -d --build`, then `bash tests/e2e/smoke.sh`.
