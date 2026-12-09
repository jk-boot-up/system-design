# Status
✅ done · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, 01 HLD, 04 data, 09 API, 14 capacity, ADRs 0001–0005 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Ladder (no upscaling), probe parser, master playlist, signed tokens, filesystem and S3 blob stores, job queue with lease and retries, API, playback origin | ✅ |
| Tests | 15 unit tests pass (ladder, playlist, probe, tokens, blob store). 8 PostgreSQL integration tests (`VideoIT`: ladder and playback, ownership and limits, retry then give up, unplayable file, dead worker's lease, no double claim, delete, path whitelist) pass with `-PwithContainers` | ✅ |
| Deploy | Dockerfile with ffmpeg, compose with SeaweedFS and nginx edge, k8s with HPA (renders), CI (not run here) | ✅ |
| Test | `tests/e2e/smoke.sh`: upload → encode → play via the edge, MISS then HIT, non-video ends FAILED | ✅ passes on the compose stack (real ffmpeg) |
| **Open** | Resumable multipart upload, signed expiring playback URLs, per-title encoding, hardware encoders, live streaming, captions, thumbnails sprite, load test | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
