# 13 Observability and SLOs
A crawler's quality is **politeness and correctness**, not latency.
| SLI | Objective |
|---|---|
| requests to one host closer than the delay (should be 0) | 0 (property of the frontier, tested; sample in access logs of the test site) |
| fetches of a URL more than once within a crawl | 0 (smoke test: every page exactly once) |
| SSRF blocks that reached the network | 0 |
| crawl completion | a crawl either COMPLETES or is STOPPED; none stuck RUNNING with an empty frontier for > 1 min |
| API availability / latency | 99.9 % / p99 < 100 ms (status calls) |
**Signals now:** the crawl view (`pagesFetched`, `queued`, `skipped{reason}`, `duplicatePages`), `http_server_requests_seconds`, JVM metrics (heap matters: Bloom filter, frontier and page records are in memory). Custom Micrometer counters per outcome and a per-host latency histogram are planned.
| Alert | Condition | Severity |
|---|---|---|
| StuckCrawl | RUNNING, `queued` > 0, `pagesFetched` unchanged for 5 min | ticket |
| FailedRatio | `failed` ÷ attempted > 30 % over 10 min | ticket (network or a target down) |
| BlockedSpike | `skipped.blocked` rising | ticket (someone is feeding internal URLs) |
| HeapHigh | heap > 85 % | page (page records and queues are unbounded by crawl size beyond the limits) |
