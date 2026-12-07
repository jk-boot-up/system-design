# 15 Runbooks
**Suggestions are stale or missing a new trend**: `GET /admin/stats` — snapshot age? If old, check the database and the rebuild log; `POST /admin/rebuild` forces it. Remember: flush 1 s + rebuild ≤ 30 s + edge up to ~90 s.
**Offensive or wrong suggestion**: `POST /admin/blocked {term}`, then `POST /admin/rebuild`; purge the edge cache for the prefix if it cannot wait ~90 s. Review why it ranked (bots?).
**Database down**: suggestions keep working from memory; searches buffer (cap 100 000 distinct) and are written when it returns; beyond the cap new queries are dropped with 503. Restart a node meanwhile and it will not become ready (needs the first build): do not roll nodes during a database outage.
**Memory high**: raise `min-score` to prune the long tail, shard by language or first letter, or add memory; build allocates a second trie while the first serves, so reserve headroom for two.
**Spam campaign pushing a query**: block the term; add rate limits per IP at the edge; consider capping one user's influence further.
**Cold start slow**: first build streams all aged rows; a pod is not ready until it finishes (seconds for millions of rows); keep `maxUnavailable: 0` during rollouts.
