# Implementation plan
✅ done · ⏳ planned

| # | Work item | Definition of done | Status |
|---|---|---|---|
| I1 | Hash ring, vector clock, versions | distribution, minimal-movement, ordering tests | ✅ |
| I2 | Coordinator: quorums, sloppy hints, read repair, tombstones, TTL | 13 failure-injection scenarios | ✅ |
| I3 | HTTP layer, internal token, scheduled hint delivery and purge | 3 real nodes, kill and restart | ✅ |
| I4 | paste-service with failover client | 16 tests incl. failover against stub servers | ✅ |
| I5 | Compose, k8s, CI, end-to-end | smoke passes; overlays render | ✅ (CI not run here) |
| I6 | Persistence: write-ahead log + snapshot | node restart keeps its data | ⏳ |
| I7 | Anti-entropy (Merkle), membership changes | divergent replicas converge without reads | ⏳ |
| I8 | Load test | p99 within N4 on Linux hardware | ⏳ |
