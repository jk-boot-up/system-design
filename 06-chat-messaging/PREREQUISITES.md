# Prerequisites
JDK 25 · Spring Boot 4.2 · PostgreSQL 19 and Redis 8 (Testcontainers for tests) · Gradle 9.9 (wrapper) · Docker. Integration tests: `./gradlew test -PwithContainers`. Required setting: `CHAT_TOKEN_SECRET` (32+ characters, no default).
