# Status

Legend: ✅ done · 🔄 in progress · ⏳ planned

| Area | Item | Status |
|---|---|---|
| Design | SPEC, PLAN, DESIGN-PLAN, IMPLEMENTATION-PLAN, 01 HLD, 04 data design, 09 API catalogue (final), ADRs 0001–0004 | ✅ |
| Design | 02 data flow, 03 deployment, 05 sequence, 06 flow, 07 state, 08 class, 10 events, 12 security, 13 observability and SLOs, 15 runbooks | ✅ |
| Design | 11 system, module and service diagrams; all diagrams rendered to light and dark SVG; every document rendered to HTML (`tools/docs.sh`) | ✅ |
| Design | [Animated walkthrough](design/walkthrough/index.html) (3 scenarios, opened in a browser without errors) | ✅ |
| Design | 16 UI | ⏳ not applicable: no user interface in this project |
| Code | Algorithms: token bucket and sliding-window counter, in memory, exact integer arithmetic | ✅ |
| Code | Redis Lua scripts; one 15-scenario conformance suite passes on both implementations, incl. 200 parallel callers | ✅ |
| Code | Decision API (200/429, IETF RateLimit headers), rules with startup validation, Resilience4j breaker, local fallback, fail-open/closed, metrics | ✅ |
| Deploy | Dockerfile and compose stack built and run here; load test run (see design/14). k8s manifests and the CI workflow are written but were not run here | ✅ |
| Video | [VIDEO-PLAN](design/VIDEO-PLAN.md) and [6 scripts](design/video-scripts/README.md) written and checked against the code; rendering and videos last | 🔄 |
