# 03 Deployment
**Local (Docker Compose, project `crawler`).** `crawler-service` :19481 and a 30-page nginx test site :19480 with a `robots.txt`. The stack sets `CRAWLER_ALLOW_PRIVATE_ADDRESSES=true` (the test site is on a private network) and a 100 ms politeness delay; neither is a production setting. `tests/e2e/smoke.sh` crawls the site.
**Kubernetes** (Deployment, Service, HPA, PDB, NetworkPolicy; overlays dev/prod).
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--deployment.dark.svg">
  <img alt="Deployment diagram" src="diagrams/deployment--deployment.light.svg">
</picture>
| Concern | Setting |
|---|---|
| State | in memory, one process owns a crawl; run **one replica per crawl set** until the frontier is externalised (ADR 0004) — scaling out means sharding crawls by host across instances, not load balancing |
| SSRF | application guard (every hop, every resolved address) **and** an egress NetworkPolicy (defence in depth, ADR 0003) |
| Identity | `User-Agent` with a contact URL (`crawler.user-agent`); robots.txt matched on `crawler.agent-token` |
| Limits | `max-concurrent-crawls` 4, `workers` 8, pages ≤ 10 000, depth ≤ 10, per-host queue 5 000 |
| Rollouts | a restart loses running crawls: drain by waiting for COMPLETED or accept re-running |
