# Specification: a distributed message queue

## The problem

Service A has something to tell services B, C and D. If A calls them directly, A is as slow as the slowest and as unavailable as the least
available of them, and a burst that A survives may bring D down. A message queue stands in between: A hands the message over once, quickly and
safely; B, C and D take it when they can, each at its own speed, and may come back later and read it again.

The queue therefore becomes the most trusted machine in the building. When it says "I have it", the producer deletes its own copy. This system is
about what it takes to say that sentence truthfully while disks fill up, processes die and machines fall silent, and still take in hundreds of
megabytes per second.

Everything that carries a message is written by hand in this repository, in plain Java: the log on disk, the network protocol, the replication,
the choice of a new leader, the consumer groups. No existing broker runs underneath.

## Words

| Word | Meaning |
|---|---|
| **Message** | a key (may be empty), a value and a time |
| **Topic** | a named stream of messages |
| **Partition** | one append-only log; a topic is a set of partitions |
| **Offset** | the number of a message in its partition: 0, 1, 2 … |
| **Batch** | several messages that travel and are stored as one block with one checksum |
| **Segment** | one file of a partition's log |
| **Replica** | one copy of a partition; one replica is the **leader**, the others are **followers** |
| **In-sync set** | the replicas that have (nearly) everything the leader has; only they may become leader |
| **High watermark** | the offset below which every in-sync replica has every message; everything below is **committed** |
| **Leader epoch** | a number that grows with every change of leader |
| **Consumer group** | consumers that share the work: each partition is read by one member |
| **Position** | the offset where a group goes on reading a partition |

## What it must do

1. **Create a topic** with a number of partitions, a number of replicas, and a rule for how long messages are kept.
2. **Produce**: append messages to a partition. Messages with the same key go to the same partition and keep their order.
3. **Consume**: read a partition from any offset, as often as one likes. Reading removes nothing.
4. **Groups**: members of a group share the partitions, take over from each other when one dies, and save their position.
5. **Choose the guarantee per producer**: answered at once, after the leader has the message, or after all in-sync replicas have it.
6. **Keep** messages by age or by size, or keep only the newest message per key.
7. **Survive** the loss of any single broker without losing a confirmed message and without a person doing anything.

## How well it must do it

| Quality | Target | Where it is checked |
|---|---|---|
| Durability | no message confirmed with `acks=all` is lost while at least one in-sync replica survives | `ClusterTest`, `ContainerIT`, `tests/e2e/smoke.sh` |
| No doubles from retries | a batch that is sent again is stored once, also when the leader changed in between | `ClusterTest`, `ContainerIT` |
| Order | messages with one key are read in the order in which one producer sent them | the same |
| Failover | a partition has a new leader within the broker session (3 s locally) plus one network round trip | `trial` prints the longest gap that a producer sees: 4.3 to 4.7 s after a kill, up to 9.1 s after a freeze, because the producer first waits for an answer |
| Restart | the time to open the log depends on the size of one segment, not on the size of the log | `PartitionLogTest` |
| Speed | sequential disk writes, batches, no copy of message bytes in the broker | [capacity and performance](14-capacity-and-performance.md) |
| Bounded memory | no client can make a broker use more memory than configured | `ServerTest` |

## What it promises, and what it does not

**At least once** is the default of a careful consumer: work first, then save the position. A crash between the two repeats the work.
**At most once** is the same two steps in the other order. **Exactly once** as an effect is possible when the consumer stores the offset in the same
transaction as its result; the queue helps by giving every message a stable address (partition and offset) and by letting the consumer start
at any offset. The queue alone cannot promise it, because it cannot see whether the work was done.

**Order** exists inside a partition only. There is no order between partitions, and there cannot be one without giving up the parallelism that
partitions are for.

## Not built, on purpose

- **Transactions across partitions.** They need a coordinator with a two-phase commit and readers that hide aborted messages.
- **A replicated controller.** One controller decides; while it is down messages flow but no new leader can be chosen. [ADR 0005](adr/0005-one-controller-with-a-journal.md) says
  why and what a large installation should do instead.
- **Moving partitions to new brokers, more partitions for an existing topic, deleting a topic.** The [runbook](15-runbooks.md) shows the way around.
- **Single-message work queue features**: acknowledging message 7 before message 6, delays, priorities, a dead-letter queue inside the broker.
  [ADR 0001](adr/0001-a-log-not-a-queue.md) explains what follows from a log.
- **Encryption on the wire.** Connections prove that they know a secret, but the bytes are readable. See [security](12-security-design.md).

## Rules that hold at every moment

These are the invariants. Every one has a test that tries to break it.

1. After a restart, the log is a prefix of what was written: whole, correct batches and then nothing.
2. A leader is always a member of the in-sync set. The set is never empty.
3. The high watermark never passes an offset that some member of the in-sync set does not have. While a change of the set is on its way, this
   counts for the old and the new set together.
4. A consumer never sees a message above the high watermark.
5. Two replicas that have the same epoch for the same offset have the same message there.
6. A partition never has two readers in one group.
7. Only the reader that owns a partition can save the position of its group there.
