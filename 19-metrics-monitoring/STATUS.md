# Status

"Done" means it was really run on the development computer (Apple M2, 8 GB), on 1 January 2027.

| Stage | State |
|---|---|
| Unit and container tests | done: `metrics-server` 121, `alert-router` 14, `demo-shop` 5; none failed, none skipped |
| Yardsticks (part of the 121) | done: the same sums as PostgreSQL; 38 queries and 8 751 numbers equal to Prometheus |
| Benchmark of the store | done, see `tests/performance/results.md` |
| Compose, smoke test, demo, load test | done: all smoke checks pass; 304 166 samples a second over HTTP, no failed request |
| Documents, diagrams, animation | done: rendered, animation looked at in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |
| GitHub workflows | written, never run |

## Known limits

- Targets are listed in a file; there is no discovery.
- There is no query layer over many servers. Each server answers for itself.
- A pattern in a selector has no time limit of its own; only the query as a whole is limited.
- The alert router is one instance. Its state survives a restart, but while it is away nobody is told.
- One token for all callers of the API.
- A million series were tested in the index only, not as a running server: that needs about 2.6 GB for the series alone.
