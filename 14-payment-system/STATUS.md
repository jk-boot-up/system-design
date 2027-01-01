# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 1 January 2027.

| Stage | Result |
|---|---|
| Unit and container tests (PostgreSQL, Kafka) | all passed, with `./run.sh test` |
| Compose stack | six containers, healthy |
| Smoke test and demo | passed: double presses, a killed node, lost answers, an outage of the provider, reversed webhooks, reconciliation |
| Load test | no failed request, the books balanced after each run: [results](tests/performance/results.md) |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |

## Known weaknesses

- The goal of 99 percent of payments below 100 ms, without the provider's time, was not reached under load on this laptop.
- The report of the provider is read into memory as a whole; with millions of rows it has to become a stream.
- Payouts end in the books: no file goes to a bank.
- A failover of PostgreSQL is described in the runbook and was not rehearsed.
