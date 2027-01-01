# Status

Last run on 1 January 2027, on an Apple M2 with 8 GB.

| What | Command | Result |
|---|---|---|
| Unit tests, reservation service | `./gradlew test -PwithContainers` | 35 of 35 passed |
| Container tests, real PostgreSQL 18.7 and Redis 8.4.8 | the same run | 39 of 39 passed |
| Payment simulator | `./gradlew test` | 7 of 7 passed |
| Smoke test, two nodes, also with the provider and Redis stopped | `./run.sh demo` | Passed |
| Load test | `./run.sh load` | No failed request; [numbers](tests/performance/results.md) |
| Kubernetes overlays `dev` and `prod` | `kubectl kustomize` | Both render |
| Animation | `tools/docs.sh` opens every step in a browser | 9 scenarios, 58 steps, no error |

## Found by the tests and corrected

- A node that started second waited for the other to create the demo hotels, longer than its socket timeout, and stopped. It no longer waits.
- Room types with more than 999 rooms got a room number twice. Numbers now grow with the count.
- The pause after a Redis failure used the wall clock, so a corrected clock could have kept the cache switched off. It now uses the monotonic clock.

## Not run

- The manifests were not applied to a cluster, and the GitHub workflows have not run yet.
- No failure of PostgreSQL was provoked while guests were booking; the runbook for it is untested.
- One load run of about a minute; no endurance test, and no test with tables of production size.

## Known limits

- No user interface. One room type per reservation. Dates cannot be changed, only cancelled and booked again.
- Limits on requests per client are left to a gateway that is not part of this project.
- The events use a Redis stream; if Redis loses it, it must be filled again from the outbox by hand.
