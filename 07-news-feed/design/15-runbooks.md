# 15 Runbooks
**Redis lost or restarted**: nothing to restore. The first read per user rebuilds its timeline from PostgreSQL (slower once). Expect a database load spike proportional to active users: pre-warm by scaling read replicas; protect PostgreSQL with a concurrency limit on rebuilds if it hurts.
**A user says a followed account's post is missing**: (1) post exists and not deleted in PostgreSQL? (2) the author is a celebrity? then it should be pulled: check `follows` and the author's counter; (3) normal author: the node may have died during fan-out: force a rebuild by deleting `feed:built:{user}` and `feed:{user}` (next read rebuilds).
**Feed has duplicates or goes backwards**: a bug; check that cursors are passed unchanged as strings (JavaScript clients must not parse ids as numbers).
**Celebrity threshold change**: set `celebrity-threshold`; no migration; already-pushed posts stay; new posts follow the new rule.
**Duplicate ids suspected** (two pods with the same node id): stop the extra pod, fix node-id allocation; ids already issued by both remain unique per `(ms, sequence)` only by luck — check `posts` for primary key violations in logs.
**Slow feed for users who follow many celebrities**: pull cost grows with celebrities followed; cap or cache their recent posts per celebrity in Redis (open).
