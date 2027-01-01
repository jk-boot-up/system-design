# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 1 January 2027.

| Part | Result |
|---|---|
| matching-engine and exchange-gateway | 125 tests, none failed, with a real PostgreSQL where one is needed |
| Compose stack | four containers, healthy, 1.2 GB of limits |
| Smoke test and demo | passed, also directly after the load test; each one kills the primary |
| Load test and benchmark | no order refused or lost, same digest on both nodes: [results](tests/performance/results.md) |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |

## Known weaknesses

- Just after the start, the slowest one percent of orders miss the goal of 50 ms.
- On one computer the history writer slows trading down, because both share processors and disk.
- The history can be minutes late after a burst.
- Both engines run on one machine, so the loss of a machine was never tested.
