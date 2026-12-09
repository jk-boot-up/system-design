# Status
✅ done · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data, 09 API, 14, ADRs 0001–0006 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Text normalisation; radix trie with top-k at nodes; ingest (rate limit, dedupe, in-memory counting, batch flush); decayed counters; snapshot build and atomic swap; suggest API with Cache-Control, stale-while-revalidate, ETag/304; blocklist; admin | ✅ |
| Tests | 5 unit (trie equals brute force for every prefix of 3 corpora × k = 1, 3, 10; ranking and ties; normalisation; 300 k-query build and lookup timing) + 8 PostgreSQL integration (ranking, minimum score, decay and trends, repeat/throttle, blocklist, 3 200 concurrent searches none lost, HTTP caching and 304, auth) | ✅ |
| Deploy | Dockerfile, compose with two nodes and an nginx edge cache, k8s (overlays render), CI (not run here) | ✅ |
| Test | `tests/e2e/smoke.sh` passes: 13 users through both nodes, nodes agree, edge MISS then HIT, 304, blocked word | ✅ |
| **Open** | Personalisation; typo tolerance; word-level matching; trending trie for breaking news; sharded or array-encoded trie beyond ~10 M queries; snapshot built by a job and shipped; PII scrubbing; request-rate load test | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
