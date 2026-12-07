# News feed

A social feed with the central design question answered in code: **fan-out on write for ordinary authors, fan-out on read for
celebrities** (hybrid). Time-ordered Snowflake ids, cursor pagination, Redis timelines that can always be rebuilt from PostgreSQL,
no work spent on inactive users. Java 25, Spring Boot 4.2, PostgreSQL 19, Redis 8.

| Read | |
|---|---|
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | Done/open, tools |
| [Specification](design/SPEC.md) · [Design documents](design/README.md) | Requirements, the push/pull decision, ADRs |

```
07-news-feed/
├─ design/
├─ services/feed-service/   posts, follow graph, hybrid timeline; stateless nodes
├─ deploy/compose           PostgreSQL, Redis, two nodes (project "newsfeed")
├─ deploy/k8s               Deployment, overlays, network policy
└─ tests/e2e/smoke.sh
```
Ports 19700–19799: PostgreSQL 19732, Redis 19779, nodes 19781 and 19782. Required: `FEED_TOKEN_SECRET`.
