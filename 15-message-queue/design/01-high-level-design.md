# 01 High-level design

## The picture

```mermaid
flowchart LR
  P[Producers<br>batches, retries] -->|"acks=all"| L
  subgraph cluster[Brokers]
    L[Leader of orders-0] -->|"followers pull"| F1[Follower]
    L -->|"followers pull"| F2[Follower]
  end
  L -->|"committed messages only"| C[Consumer group<br>one reader per partition]
  C -->|"positions"| O[__offsets<br>an ordinary replicated topic]
  cluster <-->|"heartbeats and views"| K[Controller<br>who leads, who is in sync]
  K --> J[(Journal)]
```

Four ideas carry everything else.

**1. The queue is a log.** A partition is a file that grows at its end. Reading does not change it. What a consumer has done is one number, its position. So the broker keeps no state per message, any number of groups can
read the same messages, and a mistake in a consumer can be repaired by reading again.

**2. The bytes do not change.** The producer builds a batch and its checksum. The leader sets two fields and appends. Followers and consumers get the same bytes from the file. The broker's work per message is therefore
nearly zero; its work is per batch.

**3. Committed means: on every in-sync replica.** The leader knows how far each follower is from the offset that follower asks for next. The lowest one is the high watermark. Consumers see nothing above it, and only
members of the in-sync set may become leader. From these two rules follows that nothing a consumer has seen, and nothing a producer with `acks=all` was told is safe, disappears when a broker dies.

**4. One place decides, and everybody can check.** The controller chooses leaders and writes each choice down first. Every choice has a higher epoch. A broker that missed the news is not stopped by anybody; it is simply ignored, because its epoch is
old.

## What happens to one message

1. The producer hashes the key, and puts the message into the open batch of that partition. The batch leaves when it is full (64 KB), or after 2 ms, or when the batch before it is finished.
2. The leader checks size, checksum and sequence number, sets offset and epoch, and appends to the active segment. The bytes are in the page cache of the kernel now.
3. The followers' fetches were waiting. They get the new region, check it, append it, and ask for the next offset.
4. The leader raises the high watermark and answers the producer. Waiting consumers get the batch by `sendfile`.
5. The consumer works, then saves its position. The position goes the same way as any message.

## The parts and why they are separate

| Part | Job | Why not somewhere else |
|---|---|---|
| Producer library | batches, partition by key, retries with sequence numbers | only the producer knows that two requests are the same attempt |
| Broker | logs, replication, waiting fetches | |
| Controller | leaders and in-sync sets | brokers that elect among themselves need a majority vote per partition; with three copies that would survive one failure, the in-sync set survives two |
| Coordinator (inside a broker) | members and positions of a group | next to the data it needs: it leads the partition that holds these positions |
| Consumer library | fetching ahead, heartbeats, handing over | only the consumer knows when it has finished with a message |

## Where the guarantees come from

| Failure | What protects | What it costs |
|---|---|---|
| a broker process dies | copies on others; the page cache of the kernel even survives the process | a leader is missing for one session |
| a broker's disk dies | copies on others | copying everything again |
| a broker is frozen and comes back | epochs: it cannot commit, and it cuts what only it has | nothing |
| the answer to a producer is lost | sequence numbers | 12 bytes per batch |
| all copies lose power in the same second | **only** `QUEUE_FLUSH=always` | see [ADR 0003](adr/0003-copies-instead-of-fsync.md) |
| a consumer dies | the saved position | the messages since then are handled twice |
| a consumer hangs | it leaves the group when it does not poll for too long | the same |
| the controller dies | views stay valid; messages flow | no elections until it is back |

## The three hard questions

**How can a retry be harmless when the leader has changed in between?** The new leader never spoke to the producer. But producer id and sequence number are inside the batch, so whoever has the log also has the memory. See
[sequences](05-sequence-diagrams.md).

**How do two logs that have parted become the same again?** By comparing epochs, not offsets. Both may have a message 57, but written by different leaders. The follower names the epoch of its last message, the leader answers where that epoch ended, and
the follower cuts there.

**How does a partition get a new reader without a moment with two?** The coordinator keeps two facts apart: who should read (changes at once) and who may still be reading (changes only when the old reader says so, or has been silent for a session). A member
that cannot reach the coordinator for a session stops by itself. Its session starts when it *sends* the heartbeat, the coordinator's when it *receives* it, so the member always gives up first.
