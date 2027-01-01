# 09 API catalogue

Base path `/api/v1`. JSON in and out. Errors are problem documents (RFC 9457) with a stable `code`. Unknown fields are refused, so a misspelt field is noticed.

| Method and path | Who | Purpose |
|---|---|---|
| `POST /dev/token` | local only | a sign-in token for any player id; 404 unless `LEADERBOARD_DEV_TOKENS=true` |
| `POST /runs` | player | start a game; the answer holds the signed ticket |
| `POST /scores` | player | hand in the ticket and the score |
| `GET /boards` | everybody | the three open boards with start, end and number of players |
| `GET /boards/{board}/top?limit=10&offset=0` | everybody | the head; `limit` up to 100, `offset` up to 900 |
| `GET /boards/{board}/players/{player}?rank=auto` | everybody | rank of a player: `auto`, `exact` or `approx` |
| `GET /boards/{board}/players/{player}/neighbours?radius=3` | everybody | the player and up to 25 on each side |
| `GET /admin/reviews` | moderator | the oldest 100 scores that were set aside, with the reason |
| `POST /admin/reviews/{runId}` | moderator | `{"approve": true}` or `false` |
| `POST /admin/players/{player}/ban` | moderator | remove from the open boards, for good |

`{board}` is `daily`, `weekly` or `season` for the one that is open now, or a full id: `daily-2026-12-31`, `weekly-2026-W53`, `season-12`.

## Handing in a score

```http
POST /api/v1/scores
Authorization: Bearer <player token>

{"runToken": "cnVufDE3...", "score": 840}
```

```json
{"runId": "5f0c...", "player": "mira", "score": 840, "acceptedAt": "2026-12-31T12:00:05Z", "status": "RANKED",
 "improvedBoards": ["daily-2026-12-31", "weekly-2026-W53", "season-12"]}
```

| Status | Meaning | What the client does |
|---|---|---|
| 201 | counted | show it |
| 200 | this run was handed in before; the earlier result is returned | show it |
| 202 | taken, set aside for a moderator | say thank you |
| 409 `run-already-used` | the same run with another score | a bug or a cheat; do not retry |
| 409 `run-superseded` | a newer run was started | drop it |
| 422 `run-invalid` | the ticket is forged or older than 30 minutes | drop it |
| 503 `try-again` | the database did not answer | send **the same** request again after `Retry-After` |
| 503 `busy` | this node is already working on 32 requests | the same, on any node |

The run id is the idempotency key. The client does not invent one and cannot forget it.

## A rank

```json
{"board": "season-12", "source": "shards", "player": "mira", "rank": 512340, "exact": false, "marginPercent": 1.0,
 "score": 1204, "reachedAt": "2026-12-20T18:11:09Z", "players": 1000000}
```

- `exact: false` means estimated: at the time of the last summary (at most about five seconds ago) the true rank was within `marginPercent` percent of the shown one. An interface should show it rounded, "about 512,000".
- `source` is `shards`, `database` (a shard is missing) or `final` (the board is closed). It is there for people who run the system; clients may ignore it.
- `players` is taken from the last summary, and 0 while there is none.

## Why offset stops at 900

Page 90,000 of a leaderboard would make every shard send everything ahead of it. Nobody reads it; people look at the head and at themselves. The head is `top`, "themselves" is `neighbours`, and both cost the same at any size.
