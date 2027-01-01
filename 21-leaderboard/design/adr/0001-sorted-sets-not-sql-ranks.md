# 0001 Sorted sets, not SQL ranks

## Context

Head, rank and neighbours have to be fast for any player on a board with millions. The scores are in PostgreSQL anyway. The question is whether the boards can be read from there too.

## Options

| Option | Head | Neighbours | Rank | Costs |
|---|---|---|---|---|
| Count in SQL with an index on the order | fast | fast | touches every row ahead | grows with the rank |
| Store the rank as a column | fast | fast | one row | one score near the top changes a million rows |
| A view of all ranks, renewed every minute | fast | fast | one row | sorts the whole board each time; up to a minute old |
| **Redis sorted set** | fast | fast | about log n steps | a second store that can disagree with the first; all of it in memory |
| Hand-written skip list in the service | fast | fast | about log n steps | one node only, see [0009](0009-skip-list-by-hand.md) |

Counting measured on the season board with a million players, from an index and without other load (`tests/performance/load.sh`):

| Rank | Time in PostgreSQL |
|---|---|
| 100 | 0.2 ms |
| 10,000 | 1.2 ms |
| 100,000 | 10.9 ms |
| 500,000 | 37.7 ms |
| 990,000 | 97.0 ms |

The average player is in the middle. At 500,000 a count keeps one processor core busy for 37.7 ms, so one core answers about 26 such questions a second. The peak in [14](../14-capacity-and-performance.md) asks for 5,800 ranks a second.

## Decision

The open boards are sorted sets in Redis. PostgreSQL keeps the truth and the same order in an index, for the days without Redis.

## Consequences

- Two stores can differ. [0003](0003-ledger-and-outbox.md) and [0006](0006-redis-without-disk.md) deal with that; it is the price of this decision.
- The head and the neighbours do not suffer without Redis: an index does those just as well. Only counting does. It is limited to four at a time per node and to 500 ms.
- All open boards must fit into memory: 100 bytes per entry, measured.

## When to choose differently

- **Up to about ten thousand players**, count in SQL. At rank 10,000 it takes 1.2 ms, and there is no second store to run.
- If only the head is ever shown, SQL is enough at any size.
- If ranks may be an hour old, compute them once an hour with a window function and store them.
