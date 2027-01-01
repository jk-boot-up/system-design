# 04 Database design

Two databases that know nothing of each other: `auction` and `settlement`. Here they share one PostgreSQL to save memory.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--database-design.dark.svg">
  <img alt="Database design diagram" src="diagrams/database-design--database-design.light.svg">
</picture>

## Why the tables look like this

**`auction` holds the present, `bid` holds the past.** The price could be computed from the bids, but then each decision would read them all. The row is the truth for the next bid; the history is the proof. A test
replays the history and compares it with the row.

**`bid` has only accepted bids.** Under load most bids are refused, and there is nothing to remember about them. The primary key `(auction_id, seq)` keeps the bids of an auction next to each other in the index, in order, and would
refuse a number that is given twice. If the locking ever had a mistake, the database would say so.

**The answer is stored with the bid** (`outcome`, `price_after`, `minimum_after`, `ends_at_after`). A retry gets the same answer as the first time, although the auction has moved on.

**Constraints guard the rules that must never break**: the price is not above the leader's maximum, a seller does not lead their own auction, `SOLD` needs a leader, `PAID` needs a charge.

## Indexes

| Index | For |
|---|---|
| `auction_due (ends_at) WHERE status = 'OPEN'` | The closing job. It contains open auctions only, so its size does not grow with the years |
| `bid (auction_id, idem_key, bidder)`, unique | Finding retries, and stopping doubles |
| `outbox_due (next_attempt_at)` | The relay |
| `settlement_due (next_attempt_at) WHERE status = 'DUE'` | The settlement worker |

`auction` has a fill factor of 70. A normal bid changes no indexed column, so PostgreSQL can write the new version of the row into the same page and leave the indexes alone (a heap-only update). Only an extension touches
`auction_due`. In the load test 99.8 % of all updates were of this kind (16,394 of 16,425).

## The transaction of a batch

```sql
BEGIN;
SELECT … FROM auction WHERE id = $1 FOR UPDATE;               -- waits at most 2 s (lock_timeout)
SELECT clock_timestamp();                                     -- after the lock, on purpose
SELECT * FROM bid WHERE auction_id = $1 AND idem_key = ANY($2);
-- the rules decide in memory
INSERT INTO bid … ;                                           -- one round trip for all rows
UPDATE auction SET price = …, seq = … WHERE id = $1;
INSERT INTO outbox … ;                                        -- one per person who lost the lead
COMMIT;                                                       -- one flush to the disk for the whole batch
```

Isolation is PostgreSQL's default, `READ COMMITTED`. It is enough because each transaction locks the one row on which it decides, and reads it with the lock. A higher level would only add retries.

**Deadlocks** cannot happen between bids: a batch locks one auction row. The closing job locks several, but skips those that are locked, so it never waits while it holds something.

## Growth

Around 10 million accepted bids a day at about 300 bytes with indexes (measured after the load test) are 3 GB a day. Two steps, in this order: partition `bid` by month and move months older than 90 days to cheap storage; later split everything by
`auction_id` over several databases. All tables of `auction` except `outbox` carry the auction's number, and no transaction touches two auctions except the closing job, which works per database anyway.
