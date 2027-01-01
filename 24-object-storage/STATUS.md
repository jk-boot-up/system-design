# Status

What was really run, on an Apple M2 laptop with 8 GB of memory, Docker with 4 processors and 4 GB, on 1 January 2027.

| Part | Result |
|---|---|
| Tests of the storage node | 31, none failed: volume files, damaged disks, crashes, compaction, HTTP |
| Tests of the gateway | 65, none failed: the erasure code, placement, listing, signatures, memory budget, and everything together on PostgreSQL 18.7 |
| Compose stack | PostgreSQL, seven nodes and two gateways, healthy, 2.0 GB of limits |
| Smoke test | passed: both gateways, ranges, parts, a flipped bit, two dead nodes, a rebuild, a returned node, kill -9, delete and compact |
| Load test | three runs, no error and no restart: [results](tests/performance/results.md) |
| Animation | every step played in a browser, in light and dark |
| Kubernetes | both overlays render; never applied to a cluster |

## Known weaknesses

- Large writes reach 55 MB/s here. Seven nodes sync to one disk.
- While a lost node is being rebuilt, reads of large objects are several times slower. The repairer limits how many shards it works on, not how much of the disk it takes.
- A read of a few bytes from a damaged stripe needs more memory than the budget counts for it.
- All nodes ran on one machine. The loss of a whole zone was simulated by stopping containers.
