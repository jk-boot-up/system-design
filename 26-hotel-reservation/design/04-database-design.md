# Database design

## Tables

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--tables.dark.svg">
  <img alt="Tables diagram" src="diagrams/database-design--tables.light.svg">
</picture>

`guest_messages` belongs to the reader of the events. `lab_nights` and `lab_claims` belong to the race laboratory and are empty except during a race.

## `room_nights`, the row everybody wants

`held` and `sold` are separate, because they mean different things to people: a hold may come back in ten minutes, a sale will not. The rule needs only their sum.

- **`CHECK (held + sold <= sell_limit)`** catches code that adds without asking. It cannot catch the lost update, because there the counter is too *small*.
- **`fillfactor = 70`** leaves 30 % of each page empty. The counters are in no index, so an update can write the new version of the row into the same page and touch no index at all.
- **`version`** is needed only by the optimistic strategy, but every strategy raises it. So strategies can be changed between two releases without a gap.
- **`price_cents`** is here because search needs price and counter together, and hotels do set prices per night.

## Which locks a transaction takes, and in which order

| Transaction | 1 | 2 | 3 |
|---|---|---|---|
| Hold | Advisory lock of the guest | New rows | Nights, by date |
| Pay, cancel, expire, settle | The reservation | New rows in the outbox | Nights, by date |
| Check-in | The reservation | The room type (front desk) | Nights, by date |
| Change of nights by the hotel | — | — | Nights, by date |

Everybody goes from left to right, and through the nights by date. A circle of waiting needs somebody who goes the other way, so there is no deadlock. A test
runs 300 overlapping bookings and cancellations at once and accepts only "ok" and "sold out".

One `UPDATE` over a date range would be shorter. But PostgreSQL does not promise in which order such a statement locks its rows, so the batch has one statement per night.

## Indexes

| Index | For |
|---|---|
| `room_nights (room_type_id, night)`, primary key | Every booking and every cache miss: a range of neighbouring entries |
| `reservations_waiting (expires_at) WHERE status IN ('HELD','PAYING')` | Sweeper and reconciler. It holds only open ones: hundreds of rows, not millions |
| `reservations_live_by_guest (guest) WHERE …` | The limit of three holds |
| `reservations_refunds`, `reservations_arrivals`, `outbox_waiting` | Partial as well: each job sees only its own work |
| `reservations_by_guest (guest, created_at DESC)` | "My reservations" |
| `reservations_by_type (room_type_id, check_in) WHERE …` | Overdue holds of a stay; the room plan |
| `one_guest_per_room` (GiST) | Rule and index in one |

## Isolation

`READ COMMITTED`, the default. Every decision is made either by one statement (the conditional update) or under a row lock that is taken before reading. If a rule needed
two unlocked reads to agree, this level would not be enough. There is no such rule here.

## Growth

| Table | Rows | Size, estimated |
|---|---|---|
| `room_nights`, 20,000 hotels × 5 types × 365 nights | 36.5 million | at about 100 bytes a row, filled to 70 %: 5.2 GB, and the primary key about 1.1 GB |
| `reservations`, 700,000 a day | 255.5 million a year | at about 400 bytes with indexes: 102 GB a year |
| `idempotency_keys`, kept for 2 days | 1.4 million | under 0.5 GB |

Nights that are over are no longer read by guests. `reservations` can be partitioned by the month of `check_in` and old months moved to an archive. The next step after that is to split by `hotel_id`: every
transaction above stays inside one hotel. Only "my reservations" crosses hotels, and a small table from guest to reservation answers it.

## Backup and recovery

A synchronous standby in another zone, so a confirmed reservation survives the loss of the primary; continuous archiving of the log for a restore to any second. After a restore
the provider knows more than the database: run the reconciler over all payment keys since that second before opening the doors.
