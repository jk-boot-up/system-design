# 15 Runbooks
**Users say messages arrive late or not at all**: sends are fine if acks arrive (stored). Check Redis (pub/sub is the live path): if it is down or slow, live delivery stops and clients see messages after the next sync. Restore Redis; clients recover by reconnecting or on gap detection. Nothing needs replaying.
**Database slow / down**: sends fail with `INTERNAL` (nothing is acked that was not stored). A hot group conversation is limited by its row lock (~1–3 k msgs/s); look for one conversation dominating (`pg_stat_activity` waits on that row).
**Node overloaded or leaking connections**: drain the node (readiness false, `preStop`), let clients reconnect elsewhere; check for slow consumers (closes by cause) and ulimits.
**Reconnect storm after a deploy or network event**: scale out before the rollout, increase `maxSurge`, add jitter to the client's reconnect delay.
**Presence wrong**: entries expire 40 s after a node dies; if "online" persists, check Redis time and that heartbeats are arriving.
**Rotating the token secret**: deploy the new secret to all nodes; tokens expire in 15 minutes; users reconnect with a fresh token.
