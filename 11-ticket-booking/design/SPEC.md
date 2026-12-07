# Ticket booking: specification
| | |
|---|---|
| Status | Draft 1 |
| Scope | Reserved-seat events: browse, hold, pay, book; flash-sale admission control |
| Stack | Java 25, Spring Boot 4.2, PostgreSQL 19, Redis 8 |

## 1. Requirements
| ID | Requirement |
|---|---|
| F1 | An administrator creates an event with a seat grid (rows × seats, one price), hold time and optional waiting room. |
| F2 | Anyone sees counts and the seat map (available / held / sold). |
| F3 | A buyer **holds** 1–6 seats at once, all or none, for the event's hold time (default 120 s). |
| F4 | A buyer has at most one live hold per event. A buyer may release a hold. |
| F5 | The buyer **confirms** a hold with a payment token; the seats become SOLD and a booking exists. Confirming again returns the same booking and charges once. |
| F6 | A hold that is not confirmed in time expires; its seats are available again immediately. A late confirm fails with 410. |
| F7 | A declined payment keeps the hold so the buyer can try another card until it expires. |
| F8 | Events with a waiting room admit buyers in arrival order at `admitPerSecond`; holding needs a pass. |
| N1 | **Never sell a seat twice, never hold a seat for two buyers**, under any interleaving, on any number of nodes. |
| N2 | No deadlock between buyers wanting overlapping seat sets. |
| N3 | A buyer who paid is never left without seats unless the payment is refunded. |
| N4 | Nodes are stateless; the database decides every race; Redis loss affects only waiting-room events. |
| N5 | Design target: 50 000 buyers arriving in the first minute for 20 000 seats (see 14: arithmetic, not measured). |

## 2. Seat state machine
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--seat-state-machine.dark.svg">
  <img alt="Seat state machine diagram" src="diagrams/spec--seat-state-machine.light.svg">
</picture>
A hold row moves ACTIVE → PAYING → CONFIRMED, or ACTIVE → RELEASED / EXPIRED; a declined payment returns PAYING → ACTIVE.

## 3. Architecture
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>
**Hold.** One transaction: lock the buyer's old hold, lock the requested seat rows `ORDER BY seat_id FOR UPDATE`, check each is AVAILABLE or HELD-but-expired, mark all HELD, insert the hold. The unique partial index on `(event, user)` for live holds is the second line of defence. Ordered locking means two transactions can never wait for each other in a cycle.
**Why the seat row, not a Redis lock.** The seat's owner and its sale must change atomically with the booking and payment record. A separate lock service adds a second place to be wrong (lock expires while the transaction is still running). The row lock is held for milliseconds, not for the hold time; the hold time is *data* (`hold_expires_at`).
**Expiry.** A HELD seat whose `hold_expires_at` has passed counts as free everywhere (queries and the hold check), so correctness never depends on a background job; the sweeper only tidies.
**Confirm.** (1) `ACTIVE → PAYING` and extend the seats' expiry to at least now + 30 s: seats cannot be taken while the card is being charged. (2) charge, outside any transaction, idempotency key = hold + token. (3) one transaction: lock the hold, sell the seats (count must equal the hold's size), insert the booking (unique per hold), `CONFIRMED`. If (3) finds the hold lost, refund.
**Waiting room.** `INCR` gives ticket numbers; one node per second advances the `admitted` counter by `admitPerSecond` (Lua, atomic); buyers whose ticket ≤ admitted get a pass (TTL 10 min).

## 4. Failure modes
| Failure | Behaviour |
|---|---|
| Node dies mid-hold | transaction rolls back; nothing held |
| Node dies while paying | hold is PAYING until its (extended) expiry, then expires; seats free. A charge that succeeded is reconciled by the provider's idempotent key (open: automatic reconciliation) |
| Payment slower than the hold | seats protected 30 s from PAYING; if still lost, payment refunded and 410 |
| Two confirms at once | second gets 409 `PAYMENT_IN_PROGRESS`, or 200 with the same booking once the first finished |
| Redis down | holds on waiting-room events fail with a server error (fail closed); others unaffected |
| Clock skew between nodes | expiry compares app clocks; skew of seconds shifts a hold by seconds, never double-sells (the row lock decides) |

## 5. Security
Bearer token; ownership checked on holds and bookings; admin list for event creation; at most 6 seats per hold and one hold per buyer limit hoarding; seat names validated; open: bot defence, per-IP rate limit at the edge, real identity provider.
