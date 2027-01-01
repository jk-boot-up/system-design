# Status

Kept current while building. "Done" means it was really run on the development computer.

| Stage | State |
|---|---|
| Code of `metrics-server`, `alert-router`, `demo-shop` | compiles |
| Unit tests | run on 1 January 2027: `metrics-server` 119, `alert-router` 14, `demo-shop` 5, all pass; benchmark run |
| Container tests (PostgreSQL and Prometheus as yardsticks) | written, not yet run |
| Compose, `run.sh`, smoke test, load test | written, not yet run |
| Kubernetes, workflow | overlays render; workflows not run |
| Documents, decision records, animation | written; rendering waits for the browser queue; values that still miss a measurement stand between @ signs |
