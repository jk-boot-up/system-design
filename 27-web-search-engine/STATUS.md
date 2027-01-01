# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 2 January 2027.

| Part | Result |
|---|---|
| Tests | 106, none failed; the searches are compared with Lucene, and with a search that skips nothing |
| Tests with containers | builder, three leaves and a root as real programs with PostgreSQL 18.7 |
| Compose stack | six containers after the builder has ended, healthy, at most 1.8 GB of limits |
| Smoke test | passed: freshness, a stalled copy, a dead copy, a dead shard, recovery, a stopped database |
| Load test | 400 searches a second without a refusal: [results](tests/performance/results.md) |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |

## Found by running it

- Two leaves that restart together can get each other's address. The root then got one half of the pages twice and called it complete. Now every call names its shard ([ADR 0006](design/adr/0006-deadline-and-partial-answers.md)).
- The root refused searches during pauses of its own garbage collector. Larger survivor spaces and a short wait for a place ended that ([document 14](design/14-capacity-and-performance.md)).

## Known weaknesses

- The pages are generated. Real ones have many languages, broken markup and spam.
- At 800 searches a second the single root is overloaded. A second one was not measured.
- Searches for a phrase are slow: 3.5 ms at the median for 50,000 pages, because positions are read for every page with both words.
