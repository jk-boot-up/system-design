# 13 Observability and service level objectives

## What we promise

A service level objective (SLO) is a promise with a number; the indicator is how it is measured.

| Indicator | Objective over 30 days | Measured by |
|---|---|---|
| Scores accepted: share of `POST /scores` that is not a 5xx | 99.95 % | `http_server_requests_seconds_count{uri="/api/v1/scores"}` |
| Head of a board under 100 ms | 99 % | `http_server_requests_seconds_bucket{uri="/api/v1/boards/{board}/top"}` |
| Rank and neighbours under 200 ms | 99 % | the same for the player paths |
| A score is visible on every node within 1 s | 99 % | outbox age; see below |
| Final standings within 5 minutes after the end of a board | every board | `board.closed_at - ends_at` |

Accepting scores gets the strictest number. A slow board is annoying; a lost record is not forgiven.

## Metrics of our own

At `/actuator/prometheus`, beside the usual ones for HTTP, the Java machine and the connection pool.

| Metric | Meaning | Look when |
|---|---|---|
| `leaderboard_submissions_total{outcome}` | ranked, quarantined, replayed | quarantined jumps: a cheat tool is going round, or the game changed its scoring |
| `leaderboard_direct_delivery_failures_total` | scores that the request could not bring to Redis | rises together with a Redis problem; the outbox makes up for it |
| `leaderboard_outbox_waiting` | rows not yet confirmed, counted every 5 s | does not fall back to near 0 |
| `leaderboard_refused_busy_total` | requests refused because 32 were already being worked on | above 0 for a minute: add nodes |
| `leaderboard_cold_shards` | shards that are empty or unreachable | above 0 for more than two minutes |
| `leaderboard_fallback_reads_total` | reads answered by PostgreSQL | above 0 at all |
| `leaderboard_ranks_total{kind,source}` | exact or estimated, and from where | exact from database is the expensive one |
| `leaderboard_summary_seconds` | time to take one summary | grows towards the interval of 5 s |
| `leaderboard_rebuild_seconds` | time to fill cold shards | after every loss |

## Alerts

| Alert | Condition | Who is woken |
|---|---|---|
| ScoresFail | more than 1 % of `POST /scores` are 5xx for 5 min | on call, at once |
| BoardFromDatabase | `leaderboard_cold_shards > 0` for 3 min | on call, at once: PostgreSQL carries the reads |
| OutboxGrows | `leaderboard_outbox_waiting > 10000` for 5 min | on call, at once |
| RedisMemory | used above 80 % of `maxmemory` | next working day; writes are refused at 100 % |
| BoardNotClosed | a board ended 10 min ago and `closed_at` is null | next working day |
| ManyDoubtful | quarantined above 1 % of scores for 30 min | moderators |

## Logs

Set `LOG_FORMAT=ecs` for one JSON object per line. Worth keeping: "filled shards", "closed", bans, and "lost its data while it was being filled". Run tickets and tokens are never logged.

There are no traces yet: a request touches one service and two stores, and the timers above separate those well enough.
