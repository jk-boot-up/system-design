# Status
✅ done · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data, 09 API, 14, ADRs 0001–0005 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Backoff + jitter, templates (HTML-escaped email), quiet hours (DST-safe), failover provider | ✅ 10 unit tests |
| Code | API (idempotent send, status, preferences, dead-letter list/retry), queue claim with `SKIP LOCKED` + leases, dispatcher with retry/dead/failed, rate limit, suppression reasons | ✅ 12 PostgreSQL tests incl. 6 concurrent dispatchers (no double send), crashed-worker takeover, rollback on bad template params |
| Deploy | Dockerfile, compose with PostgreSQL (run here), k8s (overlays render), CI (not run here) | ✅ |
| Test | `tests/e2e/smoke.sh` passes: three channels delivered, idempotent replay, opt-out, restart | ✅ |
| **Open** | **Real providers**: SES/Twilio/FCM are not integrated; shipped providers only log ([ADR 0005](design/adr/0005-simulated-providers.md)) | ⏳ |
| Open | Template management API and versions, scheduled sends, digests/batching, delivery receipts (webhooks), per-provider circuit breaker, partitioned/Kafka queue at higher scale, load test | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
