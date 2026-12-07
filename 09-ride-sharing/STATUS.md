# Status
✅ done · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data, 09 API, 14, ADRs 0001–0005 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Geohash (encode/decode/neighbour blocks, date line, poles), haversine, GeoIndex over a pluggable directory, Redis directory, trip state machine, offers/decline/expiry sweeper, surge and fare, REST API, signed tokens | ✅ |
| Tests | 14 unit tests (index equals brute force in 3 regions incl. Oslo and Fiji across the date line) + 9 PostgreSQL + Redis integration tests (full trip, decline, expiry, 12 racing riders vs 3 drivers, stale/busy drivers, cancel, surge, validation) | ✅ |
| Deploy | Dockerfile, compose with two nodes (run here), k8s (renders), CI (not run here) | ✅ |
| Test | `tests/e2e/smoke.sh` passes against the compose stack | ✅ |
| **Open** | **Routing**: distance and ETA are straight-line × 1.3 at 30 km/h; no road network, traffic or real route ([ADR 0005](design/adr/0005-straight-line-estimates.md)) | ⏳ |
| Open | Push to drivers (they poll for offers), live trip tracking and payment, ratings, pooling, batched/optimal matching instead of greedy nearest, H3 instead of geohash, load test of location updates | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
