# Implementation plan
| # | Item | Done when | Status |
|---|---|---|---|
| I1 | Chunker | an insertion at the front changes ≤ 4 chunks; fixed-size shares ≤ 1 | ✅ |
| I2 | Chunk API, proof of possession, hash check | other user cannot read or reference unproven chunks | ✅ |
| I3 | Commit, versions, conflicts, idempotent retry | 10 devices, same base: 1 winner, 9 conflicted copies | ✅ |
| I4 | Journal and long poll | 40 concurrent commits give seq 1..40 | ✅ |
| I5 | Move, delete, restore, pruning, GC | rename moves no chunk; GC never frees a referenced chunk | ✅ |
| I6 | Compose, k8s, CI, journey | SyncSmoke passes | ✅ (CI not run here) |
| I7 | Desktop client, sharing, quotas | | ⏳ |
