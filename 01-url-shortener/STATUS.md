# Status

Legend: ✅ done · 🔄 in progress · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, DESIGN-PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 database, 09 API, 14 capacity, ADRs 0001–0007 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | url-service: keys, validation, REST API, PostgreSQL, cache invalidation (39 tests) | ✅ |
| Code | redirect-service: 3-level cache, 301/302/404/410, non-blocking click events (15 tests) | ✅ |
| Code | click-analytics: Kafka batch consumer, daily counts in PostgreSQL, stats API (5 tests) | ✅ |
| Deploy | Dockerfiles, compose stack (run here), k8s base + dev/prod overlays (rendered with kubectl), CI workflows (not run here) | ✅ |
| Test | End-to-end smoke (`tests/e2e/smoke.sh`) passes on the compose stack; redirect load test within budget at 4 and 32 concurrent | ✅ |
| Open | 20k redirects/s on Linux hardware; creation load test; CI run on GitHub; hot-reload of deny-list; abuse report endpoint | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [7 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |

Known accepted behaviours: a deleted link may still redirect for up to 5 s (in-process cache); click counts are at-least-once.
