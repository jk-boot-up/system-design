# 10 Event and message catalogue
The crawler emits no events; its observable messages are the HTTP API and the crawl counters. Messages that matter to *other people's servers*:
| Message | To | Content | Rules |
|---|---|---|---|
| `GET /robots.txt` | every origin, once per hour (1 min after a failure) | `User-Agent: JKBootUpCrawler/0.1 (+contact URL)` | fetched through the same SSRF-guarded path as pages |
| `GET <page>` | origin | same User-Agent, `Accept: text/html` | one at a time per host, delay ≥ 1 s or the host's `Crawl-delay`; no cookies, no credentials |
Crawl view counters (the `skipped` map, keyed by reason): `robots`, `not_html`, `too_large`, `http_error`, `blocked`, `too_many_redirects`, `failed`, `error`, plus `duplicatePages` — the closest thing to an event stream; a future version would publish `PageFetched {crawl, url, status, hash}` and `LinkDiscovered {from, to}` to a topic so extraction, indexing and storage can scale independently (not built).
