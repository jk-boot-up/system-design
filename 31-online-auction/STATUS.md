# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 2 January 2027.

| Part | Result |
|---|---|
| Tests of the auction service | 74, none failed: the rules, two nodes on one row, the end, retries, live events, with PostgreSQL 18.7 and Redis in containers |
| Tests of the settlement service | 9, none failed |
| Compose stack | five containers, healthy, 1.5 GB of limits |
| Smoke test | 22 checks passed: bids on two nodes, an extension, one ending, one payment, settlement down, Redis down |
| Load test | [results](tests/performance/results.md) |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |

## Known weaknesses

- On 500 auctions this laptop carried 780 accepted bids a second. The assumed peak is 1,000, so the real limit of one database was not found.
- 500 viewers on a node were measured. The limit of 5,000 is set by configuration and not proven.
- The payment provider is a part of the settlement service that only pretends. A real one has more ways to fail.
