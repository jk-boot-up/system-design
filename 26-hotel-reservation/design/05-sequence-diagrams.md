# Sequences

Time runs downwards. In each picture, look for two things: where a transaction begins and ends, and what would happen if the process died at that line.

## A hold

Everything that only this guest needs is done first; the nights, which everybody wants, come last. From the batch to the commit, other guests of the same nights are waiting.

- **Dies before the commit:** PostgreSQL rolls back; no room is taken. The guest sends the same key again and gets a fresh attempt.
- **Dies after the commit, before the answer:** the room is held. The same key now finds the first reservation and returns it.
- **Dies before the delete in Redis:** search shows an old number for 30 seconds at most.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-hold.dark.svg">
  <img alt="A hold diagram" src="diagrams/sequence-diagrams--a-hold.light.svg">
</picture>

## A payment

Two short transactions with a network call between them. The first one commits the *intention*; without it nobody could know after a crash that money may have moved.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-payment.dark.svg">
  <img alt="A payment diagram" src="diagrams/sequence-diagrams--a-payment.light.svg">
</picture>

## The answer is lost

The reconciler runs on every node, every three seconds, and looks for payments that are older than the payment window (20 seconds by default, 5 in the local stack). The window is longer than the
3-second limit of the call, so it does not disturb a payment that is merely slow. Two reconcilers may settle the same key: the provider gives both the same answer, and the second one finds that the status is no longer `PAYING`.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-answer-is-lost.dark.svg">
  <img alt="The answer is lost diagram" src="diagrams/sequence-diagrams--the-answer-is-lost.light.svg">
</picture>

If the charge had never arrived, `settle` would have closed the key. The reservation would go back to `HELD`, and a late charge with this key would be refused.

## A search next to a booking

This is the one race that is left open on purpose. Each line on its own is correct; only the order is unlucky.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-search-next-to-a-booking.dark.svg">
  <img alt="A search next to a booking diagram" src="diagrams/sequence-diagrams--a-search-next-to-a-booking.light.svg">
</picture>

## Events

The relay takes a database lock, so only one node sends at a time and the order of one reservation is kept. If it dies between sending and committing, it sends again. The reader makes the repetition harmless.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--events.dark.svg">
  <img alt="Events diagram" src="diagrams/sequence-diagrams--events.light.svg">
</picture>

## The same request, sent twice

A phone loses its connection and repeats the request. Both copies are on their way at once, at different nodes.

```mermaid
sequenceDiagram
  participant G as Phone
  participant A as Node 1
  participant B as Node 2
  participant D as PostgreSQL
  G->>A: POST, key k1
  G->>B: POST, key k1 again
  A->>D: lock guest "anna"
  B->>D: lock guest "anna" (waits)
  A->>D: k1 unknown: insert, take nights, COMMIT
  D-->>B: lock granted
  B->>D: k1 is known, same request
  B-->>G: 200, the same reservation, Idempotent-Replay
  A-->>G: 201
```

The lock is per guest, so it never makes two different guests wait for each other. It also makes the count of open holds reliable. A refused attempt leaves no key behind: the whole transaction is rolled
back, so the same key may succeed a minute later, when a room has become free.

## Arrival in a full house

```mermaid
sequenceDiagram
  participant C as Clerk
  participant N as Node
  participant D as PostgreSQL
  participant P as Provider
  C->>N: check-in of reservation 11
  N->>D: lock the reservation, then the room type
  N->>D: rooms with no overlapping assignment?
  D-->>N: none of 10
  N->>D: WALKED, refund PENDING, event, sold − 1, COMMIT
  N-->>C: WALKED
  N->>P: refund (job, repeated until confirmed)
  P-->>N: REFUNDED
  N->>D: refund DONE
```

Locking the room type makes two clerks take turns. Should some code forget this lock, the exclusion constraint on `room_assignments` refuses the second guest in one room.
