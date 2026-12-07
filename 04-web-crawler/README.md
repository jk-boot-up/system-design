# Web crawler

A polite, bounded web crawler: breadth-first frontier with one queue per host, robots.txt (RFC 9309), Bloom-filter URL
deduplication, content-duplicate detection, an SSRF guard. Java 25, Spring Boot 4.2, jsoup.

| Read | |
|---|---|
| [Status](STATUS.md) | Done, open, next |
| [Specification](design/SPEC.md) | Requirements, capacity, architecture, flows, failure modes |
| [Design documents](design/README.md) | Plans, high-level design, data, API, ADRs |
| [Prerequisites](PREREQUISITES.md) | Tools and ports |

```
04-web-crawler/
├─ design/
├─ services/crawler-service/   core (frontier, Bloom filter, robots, normaliser, link extractor), fetcher, engine, REST API
├─ deploy/compose              crawler + a 30-page nginx test site (project "crawler")
├─ deploy/k8s                  Deployment + overlays, network policy denying private ranges
└─ tests/e2e/smoke.sh          crawls the test site, checks robots and exactly-once fetching
```

```
cd deploy/compose && docker compose up -d --build && bash ../../tests/e2e/smoke.sh
curl -X POST localhost:19481/api/v1/crawls -H 'Content-Type: application/json' -d '{"seeds":["http://site/"],"maxDepth":3}'
```
Host ports 19400–19499: test site 19480, crawler 19481.
