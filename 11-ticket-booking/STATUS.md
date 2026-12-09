# Status
✅ done · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data, 09 API, 14, ADRs 0001–0005 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Events and seat grid; hold (all-or-nothing, ordered locks, lazy expiry, one live hold per buyer); release; confirm (payment outside the transaction, protection while paying, idempotent, refund on loss); sweeper; waiting room; seat-map cache | ✅ |
| Tests | 3 unit + 9 integration tests (PostgreSQL + Redis): 50 racers one seat, overlapping triples without deadlock, 300 buyers/100 seats never double-sold, expiry without sweeper, idempotent confirm, declined retry, slow payment refunded, limits and validation, waiting room order and rate | ✅ |
| Deploy | Dockerfile, compose with two nodes, k8s (overlays render), CI (not run here) | ✅ |
| Test | `tests/e2e/smoke.sh` passes on the compose stack | ✅ |
| **Open** | Real payment provider and webhooks; reconciliation of a charge that outlives a crash; seat-map push; general admission; bot defence; throughput load test | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
