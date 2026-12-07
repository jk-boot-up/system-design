# Implementation plan
| # | Work item | Definition of done | Status |
|---|---|---|---|
| I1 | Bloom filter, URL normaliser | FP rate within bound; spelling-variant tests | ✅ |
| I2 | robots.txt parser | RFC 9309 longest-match, wildcard, `$`, groups, Crawl-delay | ✅ |
| I3 | Frontier | politeness gap, per-host cap, BFS order, no loss/duplication | ✅ |
| I4 | Fetcher, SSRF guard, engine, API | synthetic-site end-to-end: robots, depth, duplicates, politeness gap ≥ delay | ✅ |
| I5 | Compose, k8s, CI, smoke | smoke passes; overlays render | ✅ (CI not run here) |
| I6 | Distributed frontier + durable store | restart resumes a crawl | ⏳ |
