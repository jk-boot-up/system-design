# 15 Runbooks
**Redirects slow or failing**
1. `redirect.resolve` by result: many `db`? → cache problem (below). Few `db` yet slow? → CPU/GC on the pods, scale out.
2. Redis down: `redirect.resolve{source=redis_error}` rises and every miss goes to the replica; watch replica CPU and connections, scale redirect pods only if the replica copes; restart Redis, the cache refills in minutes.
3. Replica lag high: tombstones keep deletes correct; if lag exceeds 1 min, send reads to the primary at a reduced rate.
**Creations failing (503)**: primary down → fail over; redirects continue. Unique-violation spike on aliases is normal (409).
**Click counts missing**: check `redirect.clicks` dropped, Kafka health, consumer lag, then `clicks.skipped` (malformed events). Lost clicks cannot be recovered; counts are marked approximate.
**A bad link must go now**: set `deleted_at` in SQL (the owner can use the delete token), then `DEL link:{key}` and `SET tomb:{key}` in Redis. There is no admin API or host deny-list yet.
**Key block lease storm** (many instances restarting): leases are cheap; check the sequence is not exhausted (`62^7` is huge, so only a bug causes this).
