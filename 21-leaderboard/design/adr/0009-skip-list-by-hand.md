# 0009 A skip list written by hand, beside Redis and not instead of it

## Context

"Use a Redis sorted set" is the right answer and explains nothing. What makes a rank cheap is a list that knows how many places each of its links jumps. We want that to be visible, tested and measured, and we want to be able to run without Redis.

## Options

Measured with a million players in one process (`./gradlew bench`):

| Structure | Rank of a player | Move a player | Remark |
|---|---|---|---|
| `TreeSet` of the JDK | 19,407,117 ns | not measured; a tree of this kind takes about log n steps | sorted, but it does not count: a rank walks over everybody ahead |
| Sorted array | 1,113 ns | 174,025 ns | best for boards that no longer change |
| Balanced tree with subtree sizes | not built | not built | same growth as the skip list; rotations have to keep the sizes right |
| **Skip list with spans** | 1,628 ns | 2,478 ns | next neighbour is one pointer; simple changes |

## Decision

`RankedSkipList` is written by hand in the core. `SkipListShardStore` puts a hash map beside it, which is the pair a Redis sorted set is made of, and offers the same interface as `RedisShardStore`. The default is Redis; `LEADERBOARD_STORE=memory` takes the skip list.

One contract test runs against both, with random boards full of ties. If they disagree, one of them is wrong.

## Consequences

- One node with the skip list needs no Redis at all. It fills itself from PostgreSQL at the start, by the same code that refills Redis.
- With two nodes it does not work: each node would have its own board, and only the node that takes the score would know it.
- Java objects are heavier than Redis's compact nodes, and a million players in the heap give the garbage collector work.

## When to choose differently

For one process with up to some hundred thousand players, for example one match server, the skip list alone is the smaller system. When the order never changes, sort an array once.
