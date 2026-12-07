# 15 Runbooks
**A user reports lost data**: nothing is overwritten. Look for a conflicted copy (`name (conflicted copy from …)`) and the file's versions (`GET /files/versions`, last 20); `POST /files/restore` brings an old version back as a new one.
**`CHUNK_LOST` on download**: the bytes are missing in object storage. Another device that still has the file re-uploads it (a new commit repairs the reference); check storage health and whether a delete job or a bucket policy removed objects. GC deletes rows first, so an orphan byte is harmless but a lost byte is not: investigate before running GC again.
**GC**: runs every 10 minutes under the exclusive advisory lock; commits briefly wait for it. A very long GC blocks writers: shrink its batch or run less often. To pause, set `sync.gc-interval` large. Chunks are collected only if unreferenced and idle for an hour.
**Storage grows faster than expected**: `GET /stats`; check dedup ratio, versions kept (20 per file), orphan bytes (failed byte deletes after GC leave orphans: a sweep comparing the bucket listing with `chunks` removes them).
**Device keeps conflicting**: its base version is stale (offline edits): expected; merge the conflicted copy by hand. A loop of conflicts means the client does not advance its base after a successful commit.
**Long polls timing out at the proxy**: raise the ingress idle timeout above 25 s.
**Moving a user to another shard** (future): all rows are keyed by user; copy the rows and chunks they own, flip the route.
