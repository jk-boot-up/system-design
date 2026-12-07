# 14 Capacity and performance
**Not load-tested.** The figures in SPEC §3 are estimates. What was measured: functional behaviour under failure on the 4-node compose cluster (smoke test): with one node stopped, 20 of 20 pastes were written and read, and after it restarted empty, it received 14 of the 20 (those it replicates) through hinted handoff within 30 s.
Main known limit: memory (ADR 0005). Next: a load test from a Linux host, and a memory-per-paste measurement.
