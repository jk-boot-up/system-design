# Status

✅ done · 🔄 in progress · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, DESIGN-PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data, 09 API, 14 capacity, ADRs 0001–0006 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | kv-node core: hash ring, vector clocks, quorum coordinator, hinted handoff, read repair, TTL, tombstones (22 tests, failure injection) | ✅ |
| Code | kv-node HTTP: client API, internal API with token, scheduled hint delivery and purge; 3 real nodes tested with kills (8 tests) | ✅ |
| Code | paste-service: create/get/raw/delete, expiry, failover client (16 tests) | ✅ |
| Deploy | Dockerfiles, 4-node compose cluster (run here), k8s StatefulSet + overlays (rendered with kubectl), CI workflows (not run here) | ✅ |
| Test | `tests/e2e/smoke.sh` passes: node stopped, 20 pastes still written and read, node caught up through hinted handoff (14 of 20) | ✅ |
| **Open** | **Durability**: the store is in memory. All replicas of a key restarting at once loses it ([ADR 0005](design/adr/0005-in-memory-first.md)). Next: write-ahead log + snapshot | ⏳ |
| Open | Anti-entropy (Merkle trees), dynamic membership and rebalancing, tombstone garbage collection, load test | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
