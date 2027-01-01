# Decision records

| Record | In one sentence |
|---|---|
| [0001 Sorted sets, not SQL ranks](0001-sorted-sets-not-sql-ranks.md) | counting in SQL gets slower with the rank, a sorted set does not |
| [0002 Score and time in one number](0002-score-and-time-in-one-number.md) | 31 bits of score and 22 bits of time fit into the 53 bits that Redis keeps exactly |
| [0003 Ledger and outbox](0003-ledger-and-outbox.md) | PostgreSQL holds the truth; a maximum may be delivered twice |
| [0004 Shards by player](0004-shard-by-player.md) | even load and one shard per write, paid for by asking every shard for a rank |
| [0005 Estimated ranks for the tail](0005-estimated-ranks-for-the-tail.md) | within 1 %, from 33 kilobytes of memory |
| [0006 Redis without a disk](0006-redis-without-disk.md) | one way to recover, used after every kind of loss |
| [0007 Boards begin by name](0007-boards-begin-by-name.md) | nothing runs at midnight |
| [0008 Trust](0008-server-side-trust.md) | signed tickets, a limit by time, people for the doubts |
| [0009 A skip list by hand](0009-skip-list-by-hand.md) | to see how a sorted set works, and to run without Redis |
