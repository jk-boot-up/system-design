# Architecture decision records
| # | Decision |
|---|---|
| [0001](0001-links-store.md) | PostgreSQL for links |
| [0002](0002-key-allocation.md) | Range allocation plus bijective scrambler |
| [0003](0003-read-write-split.md) | Separate redirect-service reading through a read-only role |
| [0004](0004-sharding-by-key.md) | Shard by hash of key |
| [0005](0005-click-events-async.md) | Click counting is asynchronous and lossy-bounded |
| [0006](0006-api-conventions.md) | problem+json, Idempotency-Key, delete token, disjoint alias space |
| [0007](0007-click-aggregates-in-postgresql.md) | Click aggregates in PostgreSQL for v1; ClickHouse is the scale-out path |
