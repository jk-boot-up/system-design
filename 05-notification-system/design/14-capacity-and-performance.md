# 14 Capacity and performance
Not load-tested. Measured: correctness under concurrency — 6 dispatcher threads × 10 rounds over 150 queued deliveries produced zero double sends and an empty queue (PostgreSQL 19 in Testcontainers). SPEC §3 is arithmetic. Next: a sustained-throughput test on Linux hardware, and `EXPLAIN` of the claim query at 10 M rows.
