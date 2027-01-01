# Status

| Stage | State |
|---|---|
| Compiles | done |
| Unit tests | 104 pass |
| Algorithm in JavaScript | 15 pass (`node --test tests/browser/*.test.mjs`), among them three sessions recorded by the Java side |
| Container tests | 10 pass on PostgreSQL 18.7 and Redis 8.4.8, in the same run as the unit tests: `./gradlew test -PwithContainers`, 114 tests, 1 January 2027 |
| Browser test, stack, smoke, load | written, not run |
| Kubernetes | both overlays render |
| Documents | design 01 to 13, 15 and SPEC written; 16, decision records and README written; 14 waits for the load test |
| Animation | eight scenarios written, growth and pictures to be done |
