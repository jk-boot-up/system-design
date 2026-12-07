# Implementation plan

Status: ✅ done · 🔄 in progress · ⏳ planned

| # | Work item | Definition of done | Status |
|---|---|---|---|
| I1 | url-service: `Base62`, `KeyScrambler`, `BlockAllocator` | bijection and uniqueness tests pass | ✅ |
| I2 | url-service: URL validation and normalisation | table-driven tests incl. private ranges | ✅ |
| I3 | url-service: REST API per catalogue 09, PostgreSQL via Flyway | Testcontainers tests | ✅ |
| I4 | redirect-service: three-level cache (in-process, Redis, database), negative and tombstone entries, coalescing, Redis-outage fallback | unit + Testcontainers tests | ✅ |
| I5 | Click events: redirect-service publishes (non-blocking), click-analytics aggregates into PostgreSQL, stats endpoint | unit + Testcontainers tests | ✅ |
| I6 | Compose stack `url-shortener` | `docker compose up` serves a redirect; end-to-end smoke test passes | ✅ |
| I7 | k8s base + overlays, CI workflows `url-shortener-*.yml` | overlays render with `kubectl kustomize`; workflows written, not run here | ✅ (not run) |
| I8 | Load test: redirect p99 < 50 ms | 6.7 ms at 4 and 16.8 ms at 32 concurrent on this laptop; 20k/s not reached (see 14) | ✅ (partial) |

Test strategy: unit tests for pure logic, Testcontainers for PostgreSQL and Redis, one end-to-end journey over the compose stack.
