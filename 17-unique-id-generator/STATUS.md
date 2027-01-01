# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 2 January 2027.

| Part | Result |
|---|---|
| Tests | 78, none failed; 9 of them on a real PostgreSQL 18.7 |
| Simulation | five nodes whose clocks jump and that freeze, twelve seeds, no duplicate; the control run without the rule produces some |
| Compose stack | PostgreSQL and two nodes, healthy, 0.9 GB of limits |
| Smoke test | passed: 160,000 identifiers without a duplicate, a wrong clock, a frozen database, a killed node |
| Load test, core benchmark, index comparison | [results](tests/performance/results.md) |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | the overlays render; never applied to a cluster |

## Known weaknesses

- The target of 5 ms for the 99th percentile was not met on this computer, where the load program uses the same processors: 13 ms.
- A failover of PostgreSQL to a standby was not tested.
- The index comparison has two million rows. What a billion rows do is a conclusion and not a measurement.
