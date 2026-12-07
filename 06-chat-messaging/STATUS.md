# Status
✅ done · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data, 09 API + protocol, 14, ADRs 0001–0006 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Store with gap-free per-conversation sequence, idempotent send, read cursors; Redis fan-out; presence; hub with slow-consumer cut-off; WebSocket protocol; REST API; signed tokens; per-connection frame limiter | ✅ |
| Tests | 3 unit + 9 integration tests on two real nodes sharing PostgreSQL and Redis: cross-node delivery, 40 concurrent sends gap-free, retry delivered once, offline catch-up and receipts, presence expiry, access control, flooding, bad frames | ✅ |
| Deploy | Dockerfile, compose with two nodes (run here), k8s (renders), CI (not run here) | ✅ |
| Test | `tests/e2e/ChatSmoke.java` passes against the compose stack | ✅ |
| **Open** | **Identity**: tokens are minted by a development endpoint with a shared secret; a real identity provider (OIDC/JWT) is not integrated ([ADR 0005](design/adr/0005-tokens-in-query-string.md)) | ⏳ |
| Open | **Scale-out of one conversation**: fan-out on write is capped at 200 members; big channels, sharded message store, end-to-end encryption, media, push notifications for offline users (could call project 05), message edit/delete, search, connection-count load test | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
