# 0003 Driver positions live only in Redis with a TTL
**Accepted.** A position is stale within seconds; persisting it is waste. If Redis is lost, drivers reappear with their next heartbeat (3–5 s). Entries expire after 2 minutes, matching ignores entries older than 30 s, and stale cell members are removed lazily by queries.
