# Prerequisites
JDK 25 · Spring Boot 4.2 · PostgreSQL 19 (Testcontainers for integration tests) · Gradle 9.9 (wrapper) · Docker. ffmpeg is inside the service image; the unit tests use a fake encoder.
Integration tests: `./gradlew test -PwithContainers`. Required setting: `VIDEO_TOKEN_SECRET` (32+ characters, no default). End to end: `docker compose -f deploy/compose/compose.yaml up -d --build`, then `bash tests/e2e/smoke.sh`.
