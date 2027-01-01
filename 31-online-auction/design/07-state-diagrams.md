# 07 State diagrams

## Auction

```mermaid
stateDiagram-v2
  [*] --> OPEN: created
  OPEN --> OPEN: bid accepted, seq + 1
  OPEN --> SOLD: time over, leader, reserve reached
  OPEN --> UNSOLD: time over, no bid or below the reserve
  OPEN --> CANCELLED: seller, while there is no bid
  SOLD --> [*]
  UNSOLD --> [*]
  CANCELLED --> [*]
```

"Not started yet" is not a state. It is `OPEN` with a start in the future, so no job has to switch it on. All arrows happen under the lock of the row, and no arrow leads back.

## Settlement

```mermaid
stateDiagram-v2
  [*] --> DUE: order received
  DUE --> DUE: no clear answer, again after the lease with the same key
  DUE --> DUE: refused, try again later (up to 3 times)
  DUE --> PAID: charged
  DUE --> UNPAID: refused three times
  PAID --> [*]
  UNPAID --> [*]: people decide
```

## Outbox entry

```mermaid
stateDiagram-v2
  [*] --> Due: saved with its cause
  Due --> Taken: lease of 30 s
  Taken --> [*]: delivered, deleted
  Taken --> Waiting: failed, wait 1 s, 2 s … 5 min
  Taken --> Due: the node died, lease over
  Waiting --> Due: time passed
```

`Taken` and `Waiting` are the same thing in the table: `next_attempt_at` is in the future. One column does the work of a state, a lock and a timer.
