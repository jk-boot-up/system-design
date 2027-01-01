# Status
✅ done and run here · 🔄 written, not run yet · ⏳ open

| Stage | What | State |
|---|---|---|
| Code | client library, cache node, catalogue service: compile | ✅ |
| Benchmarks | eviction policies and ring (`./run.sh bench`) | ✅ numbers in decision records 0001 and 0002 |
| Unit and cluster tests | client library 20 passed, node 51 passed (35 s). Before that two failures showed a real gap in the voting: a removed node could still answer for some milliseconds. Fixed in `Membership`, see decision record 0005 | ✅ |
| Container tests | node with the official Redis tools: 2 passed. Catalogue with PostgreSQL: waiting for its turn | 🔄 |
| Stack | `./run.sh up`, `smoke.sh` (9 checks) and `demo` passed; yardstick measured. In the load test the generator ran out of memory while recording the latencies of the near cache; fixed (buckets instead of a list), being run again | 🔄 |
| Documents | all but 14 written and rendered | 🔄 |
| Animation | 10 scenarios, 58 steps, played in a browser without errors, screenshots looked at in light and dark | ✅ |
| Kubernetes | both overlays render; not applied to a cluster | ✅ |
