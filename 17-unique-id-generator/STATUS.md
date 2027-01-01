# Status

| Stage | Result |
|---|---|
| Unit, simulation, HTTP and container tests (`./gradlew test -PwithContainers`) | 78 run, 0 failed; 9 of them on a real PostgreSQL 18.7 |
| Compose stack | builds and starts; the smoke test passed up to "A node dies", whose restart step is being repaired |
| Load test, index benchmark | being repeated |
| Rendering | open |
