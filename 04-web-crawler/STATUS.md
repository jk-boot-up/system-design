# Status
✅ done · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data, 09 API, ADRs 0001–0005 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Frontier (host queues, ready-time heap, politeness, per-host cap), Bloom filter, URL normaliser, robots.txt parser, link extractor | ✅ 11 tests |
| Code | Fetcher (manual redirects, size cap, HTML only), robots cache, SSRF guard, crawl engine, REST API | ✅ 6 tests incl. a synthetic site crawled end to end |
| Deploy | Dockerfile, compose with a test site (run here), k8s base + overlays (render), CI workflow (not run here) | ✅ |
| Test | `tests/e2e/smoke.sh` passes: 30 pages fetched exactly once, `/p13.html` excluded by robots.txt | ✅ |
| **Open** | **Distribution**: one process. Frontier partitioned by host hash across crawlers, durable queue and page store, resume after restart ([ADR 0004](design/adr/0004-single-process-first.md)) | ⏳ |
| Open | Near-duplicate detection (SimHash), recrawl scheduling, JavaScript rendering, sitemaps, priority (PageRank-like) ordering, throughput measurement | ⏳ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
