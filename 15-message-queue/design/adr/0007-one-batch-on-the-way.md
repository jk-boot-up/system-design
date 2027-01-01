# 0007 Sequence numbers, and one batch on the way per partition

## Context

An answer gets lost, or a leader dies after it has stored a batch and before it has answered. The producer cannot tell this from "never arrived". If it does not repeat, messages are lost. If it does, they may be there twice. And if other batches are already on their way, a
repetition can change the order.

## Options

| Option | Doubles | Order | Cost |
|---|---|---|---|
| Do not repeat | none | kept | messages are lost at each failover |
| Repeat without numbers | at each failover | broken, when several batches are on the way | none |
| Sequence numbers, up to five batches on the way | none | kept | the broker remembers five batches per producer; after an error the client must sort its batches again |
| **Sequence numbers, one batch on the way per partition** | none | kept | a partition carries at most one batch per round trip |
| Transactions over several partitions | none, also over partitions | kept | a coordinator with a two-phase commit, and readers that hide open transactions |

## Decision

The batch header has a producer id (63 random bits) and the sequence number of the first message. The leader keeps the newest batch of each producer and partition. The same numbers again: the old offset is the answer. A gap: refused.

One batch on the way sounds slow, but two effects repair it. While a batch is away, the next one fills; the batches grow exactly as fast as the brokers slow down. And different partitions do not wait for each other. The limit is easy to calculate: with 64 KB per batch and 3 ms per round trip, one partition carries
64 KB ÷ 0.003 s = 22 MB/s, and 48 partitions about 1 GB/s. The planned 111 MB/s are a tenth of that.

The memory of sequence numbers is not a separate structure that would need its own replication. It is derived from the log, so every follower has it, and a snapshot at the start of each segment makes a restart cheap.

## Consequences

- `whatWasConfirmedSurvivesTheDeathOfTheLeader`, the random crash test and the container tests all count doubles: none.
- A producer that gives up on a batch takes a new id, because the outcome of the old batch is unknown and the next batch would look like a gap.
- The protection covers the library's own retries. If the application calls `send` twice, or restarts and sends again, these are two messages. Against that only an event id inside the message helps.
- A random id instead of one from the controller: no request at the start, and no way to shut out an older instance of the same producer.

## When to choose differently

Over long distances (80 ms per round trip) one batch per round trip and partition is 0.8 MB/s. There several batches on the way are worth their rules. Transactions are right when one input message leads to output in several partitions and a consumer of these must never see half of it.
