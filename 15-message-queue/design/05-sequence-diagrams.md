# 05 Sequences

## A message is produced with `acks=all`

```mermaid
sequenceDiagram
  participant P as Producer
  participant L as Leader (1)
  participant F as Follower (2)
  participant G as Follower (3)
  Note over F,G: both wait inside a fetch: "send me 57"
  P->>L: batch, sequence 12 to 14
  L->>L: check, append at 57 to 59
  L-->>F: 57 to 59, high watermark 57
  L-->>G: 57 to 59, high watermark 57
  F->>L: fetch 60
  Note over L: 2 has everything before 60
  G->>L: fetch 60
  Note over L: all three have it: high watermark 60
  L-->>P: stored at 57
  L-->>F: nothing new, high watermark 60
```

Nobody sends a confirmation. The next request of a follower *is* the confirmation, because it names the offset it needs next. The producer therefore waits for one round trip between brokers on top of its own.

## The answer is lost and the leader dies

```mermaid
sequenceDiagram
  participant P as Producer
  participant A as Broker 1 (leader, epoch 5)
  participant B as Broker 2
  participant C as Controller
  P->>A: batch, producer 88, sequence 12 to 14
  A-->>B: batch with offsets 57 to 59
  Note over A: dies before it answers
  P--xA: connection lost, outcome unknown
  C->>C: no heartbeat for one session
  C-->>B: view 42: partition led by 2, epoch 6
  P->>B: who leads? then the same bytes again
  B->>B: producer 88 already wrote 12 to 14, at 57
  B-->>P: stored at 57 (duplicate)
```

Broker 2 never spoke to this producer. It knows the sequence numbers because they are in the batches it copied.

## An old leader wakes up

```mermaid
sequenceDiagram
  participant A as Broker 1 (frozen in epoch 5)
  participant B as Broker 2 (leader, epoch 6)
  participant C as Controller
  Note over A: log ends at 63, but only 60 are committed
  A->>C: heartbeat, I know view 41
  C-->>A: view 42: 2 leads with epoch 6
  A->>B: fetch 63, my last message has epoch 5, epoch 6
  B-->>A: my epoch 5 ends at 60
  A->>A: cut to 60
  A->>B: fetch 60, my last message has epoch 5
  B-->>A: 60 to 71, written in epoch 6
```

Messages 60 to 62 disappear from broker 1. No producer with `acks=all` had been told that they are safe. A producer with `acks=1` had been: this is exactly the moment in which it loses messages.

## A member joins a group

```mermaid
sequenceDiagram
  participant A as Member A (reads 0 to 3)
  participant K as Coordinator
  participant B as Member B
  B->>K: heartbeat, joining, I hold nothing
  K->>K: target: A 0 and 1, B 2 and 3
  K-->>B: granted: nothing yet
  A->>K: heartbeat, I hold 0 to 3
  K-->>A: granted: 0 and 1
  Note over A: still reads 0 and 1, finishes 2 and 3
  A->>K: save positions of 2 and 3
  A->>K: heartbeat, I hold 0 and 1
  K->>K: 2 and 3 are free
  B->>K: heartbeat, I hold nothing
  K-->>B: granted: 2 and 3
  B->>K: positions of 2 and 3?
```

Partitions 0 and 1 are read without a pause. Partitions 2 and 3 rest for about two heartbeats.
