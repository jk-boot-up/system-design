# Status

✅ done and run · 🔄 being worked on · ⏳ open

| Stage | What was really run | State |
|---|---|---|
| Code | Three roles in one service: navigation, traffic, fleet; the map page | ✅ compiles |
| Whole suite | `./gradlew test -PwithContainers`: 76 of 76 passed in 2 min 32 s, 11 of them against Kafka and PostgreSQL in containers | ✅ |
| Benchmarks | `./gradlew routingBench etaBench` run | ✅ |
| Map page | `tests/e2e/page.cjs` in Chromium against the navigation role alone: all checks passed | ✅ |
| Compose, smoke, load | Kafka did not start: its log cleaner wanted 128 MB of a 192 MB heap; the buffer is now 8 MB, to be run | 🔄 |
| Documents, animation, checker | | ⏳ |
