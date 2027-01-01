# Decision records

| Record | Decision |
|---|---|
| [0001](0001-own-worker-instead-of-a-framework.md) | A small worker of our own, not Flink or Kafka Streams |
| [0002](0002-position-and-counts-in-one-transaction.md) | The position in the log is saved in PostgreSQL, together with the counts |
| [0003](0003-watermark-delay.md) | Minutes close 30 seconds late, and late clicks are kept |
| [0004](0004-split-hot-ads-by-impression-time.md) | Partition by ad; split hot ads by device, from an impression time on |
| [0005](0005-acknowledge-and-spill.md) | Wait for all replicas, but not longer than 100 ms; keep web clicks on the disk |
| [0006](0006-replay-with-the-same-rules.md) | Corrections come from a replay with the same rules and are switched in |
| [0007](0007-sketch-for-hot-ads-exact-counts-for-money.md) | A count-min sketch finds hot ads; money is always counted exactly |
| [0008](0008-duplicates-in-memory-from-the-log.md) | Ids are remembered in memory and rebuilt from the log |
