# Status
✅ done · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data, 09 API, 14, ADRs 0001–0006 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Content-defined chunker; chunk store (directory and S3); proof-of-possession chunk API; commit with base version, conflicted copies, idempotent retry; delete, move, restore, version pruning; gap-free change journal with long poll; garbage collection under an advisory lock | ✅ |
| Tests | 6 unit (chunker: coverage and limits, insertion resilience vs fixed-size, edit locality; paths) + 10 PostgreSQL integration (delta upload, cross-user dedup and no leak, hash check, conflicts and retries, 10 racing devices, gap-free journal under concurrency, long poll, delete/move/restore, pruning and GC, validation) | ✅ |
| Deploy | Dockerfile, compose with SeaweedFS and two nodes, k8s (overlays render), CI (not run here) | ✅ |
| Test | `tests/e2e/SyncSmoke.java` passes on the compose stack: 200-byte insertion sends 1 of 23 chunks, B on the other node syncs, conflicted copy, rename moves no data, cross-user dedup | ✅ |
| **Open** | A real desktop client with a file watcher; sharing and permissions; quotas; client-side encryption; notification instead of polling; chunk scrubbing and replication checks; manifests in object storage for huge files; load test | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
