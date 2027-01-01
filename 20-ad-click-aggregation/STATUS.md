# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 1 January 2027.

| Part | Result |
|---|---|
| Tests of the aggregator | 65, none failed: counting, lateness, duplicates, limits, a killed worker, a replay, with Kafka and PostgreSQL 18.7 in containers |
| Tests of the collector | 29, none failed: tokens, the redirect, groups, Kafka that hangs, clicks kept on the disk |
| Tests of the report service | 18, none failed |
| Compose stack | six containers, healthy, 1.9 GB of limits |
| Smoke test | passed: duplicates, a crawler, a device that clicks too often, a killed worker, late clicks and a replay |
| Load test | up to 15,000 clicks a second, counted exactly: [results](tests/performance/results.md) |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |

## Known weaknesses

- A collector that dies while Kafka is away loses the web clicks of the last five seconds ([ADR 0005](design/adr/0005-acknowledge-and-spill.md)).
- The limit of the local stack was not reached, so it is calculated and not measured.
- The load test uses 250 ads. With 100,000 ads PostgreSQL would have far more to do.
- Kafka runs with one broker and one copy here. The loss of a broker was never tested.
