# 06 Decisions, step by step

## A batch arrives at a broker

```mermaid
flowchart TD
  A[batch arrives] --> B{larger than 1 MB,<br>or from the far future?} -->|yes| X1[refuse for good]
  B -->|no| C{does this broker lead?} -->|no| X2[NOT_LEADER: look again]
  C -->|yes| D{checksum right?} -->|no| X3[CORRUPT_BATCH]
  D -->|yes| E{acks=all and too few<br>in sync?} -->|yes| X4[NOT_ENOUGH_REPLICAS: try later]
  E -->|no| F{sequence number}
  F -->|the last one again| G[do not store, use the old offset]
  F -->|a gap| X5[OUT_OF_ORDER_SEQUENCE]
  F -->|the next one| H[set offset and epoch, append]
  G --> I{acks=all?}
  H --> I
  I -->|no| J[answer]
  I -->|yes| K[wait for the high watermark] --> L{still enough in sync?}
  L -->|yes| J
  L -->|no| X6[NOT_ENOUGH_REPLICAS_AFTER_APPEND]
```

All checks that can refuse come before the append, so a refused batch leaves no trace. The one exception is the last question: there the batch is already in the log. The producer repeats it, and the
sequence number makes the repetition harmless. A duplicate waits for the high watermark like a new batch, because "I have seen this" does not mean "all have it".

## The high watermark moves

```mermaid
flowchart TD
  A[a follower asks for offset n] --> B[it has everything before n]
  B --> C{is a change of the<br>in-sync set on its way?}
  C -->|no| D[take the members of the set]
  C -->|yes| E[take the members of the old and the new set]
  D --> F[lowest end of all of them]
  E --> F
  F --> G{higher than before?} -->|no| Z[nothing]
  G -->|yes| H[raise it, answer waiting producers, wake waiting consumers]
```

## A follower asks its leader

```mermaid
flowchart TD
  A[fetch: my epoch, my end, epoch of my last message] --> B{same epoch as the leader?} -->|no| X[wait for the next view]
  B -->|yes| C{does the leader's log agree<br>with this last message?} -->|no| D[cut to the point the leader names] --> A
  C -->|yes| E{has the leader deleted<br>what comes next?} -->|yes| F[start again with an empty log<br>at the leader's first offset] --> A
  E -->|no| G[append, take over the high watermark] --> A
```

## A broker falls silent

```mermaid
flowchart TD
  A[no heartbeat for one session] --> B[write: broker is gone]
  B --> C{for each partition:<br>is it in the in-sync set?} -->|no| Z[nothing]
  C -->|yes| D{is it the last member?}
  D -->|no| E[remove it from the set]
  D -->|yes| F[keep it: only it has everything]
  E --> G{was it the leader?} -->|no| Z
  G -->|yes| H[first living in-sync replica leads, epoch + 1]
  F --> I[no leader until it returns]
```
