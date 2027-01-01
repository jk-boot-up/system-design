# 0003 PostgreSQL holds the truth, an outbox feeds Redis

## Context

A score must survive a crash. A board must be fast. No single store here does both well, so there are two, and two stores can disagree: the process may die after writing to one and before writing to the other.

## Options

| Option | Good | Costs |
|---|---|---|
| Redis only, with its append-only file | one store, fastest writes | up to a second of scores is lost in a crash with the usual setting; no history to judge cheating or to recount |
| Write to Redis, copy to the database later | fast answers | a crash in between loses a score that the player has already seen |
| Write to both, one after the other | simple | a crash in between leaves them different for ever, and nobody notices |
| A log such as Kafka in front, two consumers | decouples well, replays | another cluster to run; the player waits for a consumer before seeing their own score |
| **PostgreSQL transaction with an outbox row; Redis after the commit** | nothing is lost, the player sees the score at once | every score costs a disk write; one more table |

## Decision

One transaction writes the submission, the best per board, and a row in `projection_outbox`. After the commit the request itself brings the change to Redis. The relay does it again within 200 ms and then deletes the row.

Delivering twice looks wasteful. It means the request does not have to report whether it succeeded, which would be a further database write per score. The relay deletes in batches of up to 500.

This works only because raising to a maximum can be **repeated and reordered** without changing the result. So there are no sequence numbers, no leader and no ordering between nodes. It is the reason why the boards rank by best score and not by sum.

## Consequences

- PostgreSQL limits how many scores can be taken; the measured number is in [14](../14-capacity-and-performance.md).
- Redis may be wiped at any time. See [0006](0006-redis-without-disk.md).
- A failed-over Redis replica can miss writes that the relay already deleted. Deleting the warm marker starts a new filling, which repairs it.

## When to choose differently

- **Points that add up** (experience, distance): a sum is not repeatable. Either keep the sum in PostgreSQL and send the new total, which is a maximum again as long as totals only grow, or remember processed ids per player.
- More than some ten thousand scores a second: put a log in front, partitioned by player, and write to the database in batches.
- A party game whose board lives for an hour: Redis alone is enough.
