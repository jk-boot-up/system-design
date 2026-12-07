# 0004 Fan-out skips users without a built timeline
**Accepted.** Most followers are not online; pushing to them wastes writes and memory. Only users whose timeline exists (they read recently; TTL 30 days) receive pushes; others rebuild at their next read. The check and the push are one Lua script, so it costs one round trip per follower.
