# 05 Sequence diagrams

## A job fires on time

```mermaid
sequenceDiagram
  participant L as Trigger loop
  participant F as Fire thread
  participant P as PostgreSQL
  participant A as Claim request
  participant W as Worker
  W->>A: claim, wait up to 15 s
  A->>P: any ready task? no
  Note over A: waits for a signal
  L->>P: fire times of my shards, next 60 s
  P-->>L: job 7 at 09:00:00.000
  Note over L: wheel turns every 10 ms
  L->>F: job 7 is due
  F->>P: begin, check lease and epoch (FOR SHARE)
  F->>P: lock job 7, is it still due?
  F->>P: insert run and task, next time 10:00, notify
  F->>P: commit
  F-->>L: job 7 next at 10:00
  P-->>A: notification task_ready
  A->>P: claim, SKIP LOCKED
  P-->>A: task, token 41
  A-->>W: task, token 41, lease 15 s
```

## A frozen worker comes back

```mermaid
sequenceDiagram
  participant A as Worker A
  participant S as Scheduler
  participant B as Worker B
  participant T as Target
  A->>S: claim
  S-->>A: task, token 41
  Note over A: frozen
  Note over S: lease of 41 runs out
  S->>S: reaper ends the attempt, task is READY after a backoff
  B->>S: claim
  S-->>B: same task, token 42
  B->>T: write, token 42
  T-->>B: written, highest token is 42
  B->>S: end, token 42
  Note over A: wakes up, knows nothing
  A->>T: write, token 41
  T-->>A: 409, 41 is older than 42
  A->>S: end, token 41
  S-->>A: 409 lease-lost
```

The heartbeats of worker A stop with it. If A only lost its connection, its own timer stops the task one second before the lease ends, and the target never sees the second write.

## A node takes over a shard while the old owner is firing

```mermaid
sequenceDiagram
  participant X as Old owner
  participant P as shard_lease row
  participant Y as New owner
  X->>P: begin, FOR SHARE, epoch 5 is mine
  Note over P: lease time passes
  Y->>P: take expired shards, SKIP LOCKED
  Note over Y: row is locked, skipped this round
  X->>P: commit runs
  Y->>P: next round, take it, epoch 6
  X->>P: another batch, FOR SHARE
  P-->>X: owner and epoch differ: write nothing
```
