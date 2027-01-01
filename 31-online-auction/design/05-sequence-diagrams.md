# 05 Sequence diagrams

## Two bids at the same moment on two nodes

```mermaid
sequenceDiagram
  participant D as Dev
  participant N1 as Node one
  participant P as PostgreSQL
  participant N2 as Node two
  participant F as Fay
  D->>N1: maximum 210, key a
  F->>N2: maximum 230, key b
  N1->>P: BEGIN, SELECT … FOR UPDATE
  P-->>N1: 125.00, Chen, number 3
  N2->>P: BEGIN, SELECT … FOR UPDATE
  Note over N2,P: waits
  N1->>P: clock, keys, save number 4, COMMIT
  N1-->>D: 201 LEADING, 205.00, number 4
  P-->>N2: 205.00, Dev, number 4
  N2->>P: clock, keys, save number 5, COMMIT
  N2-->>F: 201 LEADING, 215.00, number 5
```

Node two gets the row as it is after the first commit. PostgreSQL reads a locked row again when the wait is over.

## The answer is lost

```mermaid
sequenceDiagram
  participant A as Asha
  participant N1 as Node one
  participant P as PostgreSQL
  participant N2 as Node two
  A->>N1: maximum 500, key K7
  N1->>P: save number 1 with K7, COMMIT
  Note over N1: dies before it answers
  A->>N2: maximum 500, key K7
  N2->>P: lock, is K7 known?
  P-->>N2: number 1, LEADING
  N2-->>A: 200, the first answer, replayed true
```

## The end and the payment

```mermaid
sequenceDiagram
  participant J as Closing job
  participant P as Auction database
  participant R as Relay
  participant S as Settlement
  participant X as Provider
  J->>P: due rows, FOR UPDATE SKIP LOCKED
  J->>P: SOLD, order and notices into the outbox, COMMIT
  R->>P: take the order for 30 s
  R->>S: POST order with signature
  Note over S: down
  R->>P: next attempt in 1 s
  R->>S: POST order again
  S->>S: INSERT … ON CONFLICT DO NOTHING
  S-->>R: 201
  R->>P: delete the entry
  S->>X: charge, key auction-42
  X-->>S: charge id
  S->>S: PAID
```

## A viewer joins

```mermaid
sequenceDiagram
  participant V as Viewer
  participant H as Live hub
  participant R as Redis
  participant P as PostgreSQL
  V->>H: GET live
  H->>R: subscribe to this auction (first viewer only)
  H->>P: read the present state
  H-->>V: clock, then price number 7
  R-->>H: number 7 (late), ignored
  R-->>H: number 8
  H-->>V: price number 8
```

The hub subscribes **before** it reads. The other way round, a bid between the two would be missing until the next re-read.
