# 09 API catalogue
Errors: RFC 9457 problem documents with `code`.
| Method | Path | Result |
|---|---|---|
| POST | `/api/v1/crawls` `{seeds[], maxPages?=100, maxDepth?=3, sameHostOnly?=true}` | 202 + crawl view · 400 `INVALID_SEEDS` `INVALID_MAX_PAGES` `INVALID_MAX_DEPTH` `SEED_NOT_ALLOWED` `INVALID_REQUEST` · 429 `TOO_MANY_CRAWLS` |
| GET | `/api/v1/crawls/{id}` | `{state RUNNING|COMPLETED|STOPPED, pagesFetched, queued, skipped{robots,not_html,failed,...}, duplicatePages}` · 404 |
| GET | `/api/v1/crawls/{id}/pages?limit&offset` | `{total, pages[{url,depth,status,title,links,contentHash,duplicateOf}]}` |
| DELETE | `/api/v1/crawls/{id}` | 202; the crawl becomes STOPPED |
