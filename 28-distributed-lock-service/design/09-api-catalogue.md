# 09 API

HTTP with JSON. Changes and confirmed reads must reach the leader; a follower answers `421` and names it. All requests except the open ones need
`Authorization: Bearer <token>`.

## Sessions

| Request | Body | Answers |
|---|---|---|
| `PUT /v1/sessions/{id}` | `{"owner":"worker-3","ttlMs":10000}` | `201` opened, `200` was open already |
| `POST /v1/sessions/{id}/keepalive` | none | `200` renewed, `410 session-gone` |
| `DELETE /v1/sessions/{id}` | none | `204`; all its locks are free |

The client makes up the id: 16 to 64 letters, digits and dashes, a random UUID for example. So a repeated `PUT` is harmless, and the id works like a
password for the session. It is never shown to other clients.

## Locks

| Request | Body | Answers |
|---|---|---|
| `POST /v1/locks/{name}/acquire` | `{"session":"…","request":1,"waitMs":20000}` | `200 {"lock":"…","token":7,"waitedMs":12}`, `409` |
| `POST /v1/locks/{name}/release` | `{"session":"…","token":7}` | `200 {"released":true}`; `false` if this token does not hold the lock |
| `GET /v1/locks/{name}` | | `200 {"held":true,"owner":"worker-3","token":7,"waiting":2}` |
| `GET /v1/locks/{name}?consistency=local` | | The same from any node, possibly old |
| `GET /v1/locks?prefix=billing/` | | Up to 200 locks |
| `GET /v1/watch?prefix=billing/&after=120` | | Server-sent events, see [10](10-event-catalogue.md) |

Names are parts of letters, digits and `. _ : -`, separated by single slashes, up to 200 characters. `request` starts at 1 and grows with every *new*
acquire of the session; a repetition uses the same number. `waitMs` is 0 to 60,000, and 0 or nothing means "now or not at all".

## Open, without a token

| Request | Answer |
|---|---|
| `GET /` | A page that shows all nodes, twice a second |
| `GET /v1/status` | Role, term, positions in the log, counts |
| `GET /health/live` | `200` while the process works |
| `GET /health/ready` | `200` if a leader is known, else `503` |
| `GET /metrics` | Prometheus text |

## Errors

All errors have the form of RFC 9457 (`application/problem+json`) with a stable `code`:

```json
{"type":"urn:problem:locks:lock-busy","title":"lock busy","status":409,"code":"lock-busy",
 "detail":"The lock is held by worker-3.","owner":"worker-3","waiting":0}
```

| Status | Code | What the client should do |
|---|---|---|
| 400 | `bad-request`, `bad-lock-name`, `bad-session-id` | Correct the program |
| 401 / 403 | `unauthorized` / `forbidden` | Use the right token or name |
| 409 | `lock-busy`, `wait-timed-out` | Try later or do something else |
| 409 | `already-held` | Use another session; locks are not re-entrant |
| 409 | `old-request` | Nothing has happened; use a new number |
| 410 | `session-gone` | Stop the work, open a new session |
| 413 | `too-large` | A body has at most 16 KB |
| 421 | `not-leader` | Ask the node in `leader`; without one, try again shortly |
| 429 | `limit-reached` | Release something |
| 503 | `outcome-unknown` | **Repeat the same request with the same number** |

The last row matters most. "Unknown" is an honest answer: the entry may be committed or not. A service that answered "failed" here would sooner or
later leave behind a lock that nobody knows they own.
