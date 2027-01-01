# High-level design

## The idea in five sentences

There is one counter row per room type and night. Taking a room means adding one to the counter of every night of the stay, in one transaction, and only
if every counter is still below its limit. The room is held while the guest pays, and the payment is made outside any transaction. If the
provider does not answer, the room stays taken until the provider has said what happened. Everything else — search, messages, refunds — may be a little late.

## Parts

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--parts.dark.svg">
  <img alt="Parts diagram" src="diagrams/high-level-design--parts.light.svg">
</picture>

| Part | Does | Does not |
|---|---|---|
| Search | Reads cached counters for all room types of a city, filters, prices, sorts | Promise anything |
| Booking | Runs the life of a reservation | Keep a transaction open while talking to the provider |
| Inventory | The only code that takes rooms | Know who the guest is |
| Jobs | Finish what was left half done | Need a leader: each node runs all of them |
| Events | Carry committed facts out of the database | Decide anything |

## A booking, step by step

1. The guest searches. Redis answers for most nights; PostgreSQL fills the gaps. The price is worked out from the nightly prices.
2. `POST /reservations` arrives with an `Idempotency-Key`. The node checks the dates against the *hotel's* date.
3. In one transaction: lock the guest, look for the key, count open holds, read the prices, insert the reservation and the key, and **last** take the nights.
4. If a night is full: roll back, end overdue holds that overlap, try once more, and otherwise answer `409` with the full nights.
5. After the commit, delete the nights from the cache.
6. `POST …/confirm` sets `PAYING`, calls the provider, and writes the result in a second transaction.
7. The event `ReservationConfirmed` was written in the same transaction. A relay sends it within about a second.

## Why the order inside the transaction matters

A row lock lasts until the commit. If the nights were taken first, everybody who wants the same night would also wait for the inserts that follow. With the nights last, the
lock lasts for one round trip and the commit. On a wanted night this decides the throughput; nothing else in the code matters as much.

## When a part fails

| Failure | What guests notice | What the system does |
|---|---|---|
| A node dies | One failed request; the same key can be sent again | The other nodes go on; a payment in progress is finished by the reconciler |
| Redis is down | Search is slower | Reads PostgreSQL with at most six searches at once per node; events wait in the outbox |
| Payment provider is down | "Your payment is being checked" | Status stays `PAYING`, rooms stay taken, the reconciler repeats |
| PostgreSQL is down | `503`; search still answers when the nights are cached and the hotel list is known | Nothing is sold; clients repeat with the same key |
| The sweeper stands still | Nothing | The next booking ends the overdue holds itself |
| A message is sent twice | Nothing | The event id is the primary key of the message |

## Alternatives that were not taken

Rooms instead of counters ([0002](adr/0002-count-rooms-per-night.md)), other kinds of locking ([0001](adr/0001-conditional-update-per-night.md)), more services
([0006](adr/0006-one-service-one-database.md)). A stream processor per hotel would remove all locks, but every booking would then wait for an answer from a log, and at eight bookings a second there is
nothing to win.

## Technology

| Choice | Reason |
|---|---|
| Java 25, Spring Boot 4.2 | Virtual threads make blocking code cheap; transactions, metrics and shutdown come with it |
| PostgreSQL 18 | Row locks, `CHECK`, exclusion constraints on date ranges, partial indexes: four of the rules live in the database |
| Plain SQL through `JdbcClient` | The exact statement decides about locks, so it must be visible |
| Redis 8 | Key expiry per night, and a stream that is enough for these events |
| JDK `HttpServer` for the payment simulator | Five endpoints need no framework |
