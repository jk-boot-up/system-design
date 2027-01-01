# API catalogue

Base address in the local stack: `http://127.0.0.1:20781` and `http://127.0.0.1:20782`. JSON in and out. Every identifier is **text**, because a JavaScript number is
exact only up to 2⁵³.

| Method and path | Purpose | Answers |
|---|---|---|
| `POST /v1/ids/snowflake?count=1` | 1 to 5000 ordered 64-bit identifiers | 200, 400, 503 |
| `POST /v1/ids/uuid7?count=1` | 1 to 5000 UUIDs of version 7 | 200, 400 |
| `POST /v1/series/{tag}/numbers?count=1` | 1 to 5000 numbers of a series | 200, 400, 404, 503 |
| `PUT /v1/series/{tag}` with `{"startAt": 1}` | Creates a series; operator only | 201 new, 200 exists and is unchanged, 403 |
| `GET /v1/ids/{id}` | Time, worker and sequence of an identifier | 200, 400 |
| `GET /v1/boundaries?at=2026-12-31T10:00:00Z` | The lowest identifier of a moment | 200, 400 |
| `GET /v1/ids/{id}/public-code` | The code to show to strangers | 200, 400, 404 if no key is configured |
| `GET /v1/public-codes/{code}` | The identifier behind a code; operator only | 200, 400, 403, 404 |
| `GET /v1/node` | Worker number, window, clock offset, stock of numbers | 200 |
| `POST /v1/lab/clock?offsetMs=-5000` | Moves the clock of the node; only with `IDS_LAB=true` | 200, 404 |
| `GET /actuator/health/readiness`, `/actuator/health/liveness`, `/actuator/prometheus` | For the platform | |

Operator calls carry the header `X-Operator-Key`.

## Why POST for something that creates nothing
Each call uses numbers up, so it is neither safe nor idempotent in the sense of HTTP, and no cache on the way may answer it. A repeated call is harmless, but gets
other identifiers.

## Example
```
$ curl -X POST 'http://127.0.0.1:20781/v1/ids/snowflake?count=2'
{"kind":"snowflake","ids":["132271570944000013","132271570944000014"]}
```

Within a batch the identifiers grow, but are not always neighbours: at the end of a millisecond the worker bits lie in between. So the answer lists all of them
instead of a start and a length.

## Errors
Errors follow RFC 9457, "Problem Details for HTTP APIs", with the media type `application/problem+json`:

```
HTTP/1.1 503
Retry-After: 5

{"type":"urn:problem:ids:clock-behind","title":"clock behind","status":503,
 "detail":"the clock is 5000 ms behind the last identifier","retryAfterMs":4950}
```

| Type | Status | What the caller should do |
|---|---|---|
| `clock-behind` | 503 | Ask another node now, or this one after `retryAfterMs` |
| `window-ended` | 503 | The same; if all nodes say this, the database is away |
| `no-worker` | 503 | The node has just started or is ending; ask another |
| `no-range` | 503 | Ask another node: it may still have a range |
| `unknown-series` | 404 | Correct the name, or let an operator create the series |
| `invalid-request` | 400 | Correct the request |
| `store-unreachable` | 503 | Only for creating a series: repeat later |

## Advice for callers
1. Ask for a batch, keep it in memory, and fetch the next one before it is empty. An identifier does not go bad; only its time gets a little old.
2. Fix the identifier before writing your row, and use the same one when you repeat the write.
3. On a 503 try another node once, then wait as long as `Retry-After` says, plus a random part.
