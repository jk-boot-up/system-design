# 12 Security design

A leaderboard has an unusual enemy: its own players. The attack that matters is a false score, not stolen data.

## What we defend, and against whom

| Threat | Defence here | What is left open |
|---|---|---|
| Send any score with a script | a score needs a signed run ticket, and may not exceed 1,000 + 500 points per second since the ticket was handed out | a script that waits and then sends a believable score |
| Collect a hundred tickets, wait, hand in a hundred long games | a new run replaces the one before it (`player.current_run`) | many accounts; the sign-in service has to make accounts costly |
| Use one ticket twice with a better score | the run id is the primary key of `submission` | nothing |
| Use somebody else's ticket | the ticket contains the player id and is signed | a stolen sign-in token |
| Change the time to win a tie or enter yesterday's board | only the server's clock is used; a `time` field in the request is refused | clocks of two nodes differ by milliseconds; ties are decided in whole seconds |
| Learn the rule by trial | the answer is 202 and says only QUARANTINED | patience and many accounts |
| Come back after a ban | the banned set in every shard, `banned_at` in PostgreSQL | a new account |
| Overload by asking for ranks | the estimate costs no round trip to the shards beyond one lookup; counting in SQL is limited to four at a time per node and 500 ms | request limits per client belong in the gateway and are not built here |

A server that plays the round again from the recorded inputs would find almost every false score. That depends on the game: it must be deterministic. It fits in as a second check for scores that are about to enter the top 1,000. This is not built.

## Identity and permissions

- Players: bearer token, HMAC-SHA256, 60 minutes. Moderators: the same token, with the id listed in `LEADERBOARD_ADMINS`. In production both come from the identity provider, and moderators need a second factor.
- The purpose is part of the signed text, so a run ticket never passes as a sign-in token.
- The secret must have 32 characters or the service does not start. Signatures are compared in constant time.
- `POST /dev/token` answers 404 unless it is switched on; the Kubernetes files never do.

## Network and containers

- Compose publishes on `127.0.0.1` only. In Kubernetes only the edge namespace reaches the service, and only the service reaches Redis.
- Redis has no password here. The network policy is the lock; where several teams share a cluster, add an access control list and transport encryption.
- Containers run as a normal user with a read-only file system and no capabilities.

## Data

Player ids are pseudonyms limited to `[A-Za-z0-9_-]{1,40}`. That rule also keeps ids out of trouble in Redis keys, Lua and logs. Deleting a person means deleting their `submission`, `board_best` and `player` rows and banning the id in the shards; final standings keep the place with the id replaced. There is no endpoint for this yet.

SQL uses bound parameters only. The one concatenated value is the statement timeout, an integer constant.
