# Prerequisites
JDK 25 · Spring Boot 4.2 · PostgreSQL 19 (Testcontainers for tests) · Gradle 9.9 (wrapper) · Docker. Integration tests: `./gradlew test -PwithContainers` (chunks go to a temp directory).
Required setting: `FILESYNC_TOKEN_SECRET` (32+ characters, no default). Storage: `FILESYNC_STORAGE=fs` (default, a directory) or `s3` with `S3_ENDPOINT`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`.
End to end: `docker compose -f deploy/compose/compose.yaml up -d --build`, then `(cd services/sync-service && ./gradlew classes) && java -cp services/sync-service/build/classes/java/main tests/e2e/SyncSmoke.java`.
