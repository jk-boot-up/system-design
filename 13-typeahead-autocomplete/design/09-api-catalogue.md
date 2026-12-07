# 09 API catalogue (`/api/v1`)
| Method and path | Auth | Result |
|---|---|---|
| `GET /suggest?q=&limit=` | none | `{prefix, suggestions:[{text, score}], version}`; `Cache-Control: public, max-age=30, stale-while-revalidate=60`; `ETag: W/"<version>"`; 304 for a matching `If-None-Match`; 400 `INVALID_QUERY` (over 100 chars), `INVALID_LIMIT` (1–10) |
| `POST /searches` `{q}` | bearer | 202 `{status: counted | ignored}`; 400 `INVALID_QUERY`; 429 `RATE_LIMITED`; 503 `BUSY` |
| `POST /admin/blocked` `{term}` · `DELETE /admin/blocked/{term}` | admin | 204 (effective at the next rebuild on each node) |
| `POST /admin/rebuild` | admin | flush this node's counts and rebuild now → `{flushedQueries, queries, version, builtAt}` |
| `GET /admin/stats` | admin | `{queries, version, builtAt, buffered, dropped, rows}` |
| `POST /dev/token` | none (dev only) | token |
