# 14 Capacity and performance
**Not load-tested.** Verified: an insertion of 200 bytes into a 6 MB file sent 1 of 23 chunks (SyncSmoke on the compose stack, real object storage); 10 devices committing the same base produced one winner and nine conflicted copies; 40 concurrent commits produced journal numbers 1..40.
Arithmetic. 10 M users × 10 GB average = 100 PB logical; with ~30 % dedup and versions sharing chunks, ~70 PB stored; at 1 MiB average chunk that is ~7×10¹⁰ chunk rows: sharded by hash over ~100 PostgreSQL shards (≈ 700 M rows each, ~150 B per row ≈ 100 GB each). Journal and file tables shard by user.
Commit rate: 50 k/s peak; each is ~6 statements on one user's rows ⇒ 300 k statements/s over 100 shards ≈ 3 k/s per shard: comfortable.
`missing` calls: one per commit, up to 5000 hashes (≈ 5 GB file); one indexed `ANY()` lookup.
Bandwidth: delta upload is the point: an hour of editing a 1 GB file uploads a few chunks instead of 1 GB per save.
Long poll: 10 M devices holding a request = 10 M virtual threads across ~200 nodes (50 k each); poll interval 250 ms is 40 M cheap queries/s: too many, which is why the notification channel in 01 is the first thing to build for scale.
