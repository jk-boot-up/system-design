# Status
✅ done · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data, 09 API, 14, ADRs 0001–0005 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Snowflake ids, merge, Redis timeline cache (Lua push), hybrid fan-out service, follow/unfollow backfill/cleanup, rebuild from database, cursor pagination, REST API | ✅ |
| Tests | 5 unit + 10 integration tests (PostgreSQL + Redis): pagination loses nothing, push only to built timelines, celebrity pull, interleaving, Redis loss, follow/unfollow, delete, cap, access control | ✅ |
| Deploy | Dockerfile, compose with two nodes (run here), k8s (renders), CI (not run here) | ✅ |
| Test | `tests/e2e/smoke.sh` passes against the compose stack | ✅ |
| **Open** | **Ranking**: the feed is reverse-chronological only; no engagement ranking, no ML ([ADR 0005](design/adr/0005-chronological-first.md)) | ⏳ |
| Open | Fan-out is in-process and best effort (a node crash mid-fan-out leaves some timelines without the post until rebuilt); a durable fan-out queue (Kafka) would close it. Node-id allocation on Kubernetes, media, likes/comments, notifications (project 05), load test | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
