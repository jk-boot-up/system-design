# API

Public address of the local stack: `http://localhost:21700`. Errors are problem details (RFC 9457, `application/problem+json`).

## `GET /v1/search`

| Parameter | Default | Meaning |
|---|---|---|
| `q` | required, at most 300 characters | words; `"exact phrase"`; `-unwanted`; `site:lantern-guide.test` |
| `from`, `size` | 0, 10 | part of the list; `size` up to 50, `from + size` up to 200 |
| `mode` | `all` | `all`: every word must be there. `any`: one is enough |
| `stats` | `shard` | `global`: count words over all shards first, one more round |
| `cache`, `hedge` | `true` | switches for measuring; ignored unless `SEARCH_FAULTS=true` |

```json
{ "query": "lantern wick", "matched": 409, "matchedExactly": true, "partial": false, "shards": 2, "shardsAnswered": 2,
  "searchedFor": null, "didYouMean": null, "relaxed": false, "duplicatesHidden": 1,
  "results": [ { "url": "https://lantern-guide.test/", "site": "lantern-guide.test", "title": "<em>Lantern</em> guide", "snippet": "… the <em>wick</em> …",
                 "score": 4.1, "textScore": 2.8, "linkScore": 1.3, "crawledAt": 1790000000000 } ],
  "work": { "pagesScored": 409, "blocksRead": 31, "hedges": 0, "hedgesWon": 0 }, "tookMs": 6.2, "cached": false }
```

The numbers show the shape of an answer, not a measurement. `title` and `snippet` are escaped HTML in which `<em>` is the only tag. `partial: true` means that a shard is missing or stopped early;
the status is still 200, because half an answer is useful and the caller can see that it is one. With `matchedExactly: false`, `matched` is a lower limit.

| Status | When |
|---|---|
| 400 | no word in `q`, or a parameter outside its limits |
| 503 with `Retry-After` | 64 searches were running and no place became free within 100 ms, or no shard answered |

## `PUT /v1/pages` (administrator token)

```json
{ "url": "https://example.test/a", "title": "A page", "body": "Its text", "links": ["https://example.test/b"], "crawledAt": 1790000000000 }
```

Answers `{ "outcome": "CREATED", "shard": 1, "sequence": 10021 }` with 201 for a new page and 200 otherwise. `UNCHANGED` means that a crawl with this time or a later one is stored already; sending again after a
timeout is therefore safe. The page can be found about a second later. 401 without the token, 400 for an address that is not `http` or `https`, 503 while the database is away.

## `DELETE /v1/pages?url=…&crawledAt=…` (administrator token)

Removes the page if `crawledAt` is later than the stored crawl. Outcome `DELETED` or `UNCHANGED`.

## `GET /v1/status` (administrator token)

For each shard and copy: reachable, paused by the circuit breaker, 95th percentile of its answers, and from the leaf itself the last change taken, searchable and committed, the lag, live and deleted pages, segments, bytes, version of the ranks.

## Between root and leaf (`/internal/…`, header `X-Internal-Token`)

| Call | Question | Answer |
|---|---|---|
| `POST search` | parsed query, `k`, counts or null, milliseconds left | hits, found, exact, complete, counts of the shard |
| `POST stats` | words | pages, total length, pages per word |
| `POST snippets` | page ids, words | address, title, snippet |
| `POST suggest` | one word | close words with distance and page count |
| `GET status` | | state of this copy |
| `POST fault` | delay, probability | 204; 404 unless `SEARCH_FAULTS=true` |

Each call also names the shard it is meant for, in `X-Shard`. A leaf that holds another shard answers 421, and the root asks the next copy. Addresses are given out again when containers start, so this does happen.

All of them except `fault` only read, so any may be sent twice. A leaf that finds no free place before the caller's time is over answers 503, and the root asks the other copy.
