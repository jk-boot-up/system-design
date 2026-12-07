# 01 High-level design
| Container | Responsibility |
|---|---|
| paste-service | Public API, ids, expiry, delete tokens; uses the store through a failover client |
| kv-node (×N, StatefulSet) | A replica and a coordinator: ring, local store, hint queue, repair |

Request path: client → paste-service → *any* kv node → N replicas. There is no leader, no metadata service and no proxy tier;
every node knows the whole ring from configuration.

| Quality | Response |
|---|---|
| Availability | any node coordinates; one replica down is invisible; sloppy quorum keeps writes flowing |
| Consistency | R+W>N; vector clocks expose conflicts; strict mode refuses instead of guessing |
| Scalability | consistent hashing: add nodes, move ~1/N of keys |
| Durability | replication N=3 across zones; **in-memory only (ADR 0005)** |
