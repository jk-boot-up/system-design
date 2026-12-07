# 0002 Redis holds only a rebuildable cache
**Accepted.** Timelines are derived data. Treating them as a cache means losing Redis (or an eviction) is a slow read, not data loss, and no replication or persistence is needed for correctness. The rebuild reads recent posts of non-celebrity followees (bounded by the follow limit and timeline size).
