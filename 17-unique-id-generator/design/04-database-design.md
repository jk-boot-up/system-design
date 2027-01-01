# Database design

## The coordinator's two tables
```mermaid
erDiagram
  worker_lease {
    smallint worker_id PK "0 to 1023, rows made once"
    bigint epoch "grows with every new holder"
    text owner "for people only"
    bigint reserved_until "Unix ms, exclusive"
    timestamptz changed_at
  }
  number_series {
    text tag PK "orders, customers"
    bigint next_value "start of the next range"
    timestamptz changed_at
  }
```

They hold 1024 rows and one row for each series. Identifiers themselves are never stored: a list of all identifiers would be the bottleneck that this design avoids.

**The rule for `worker_lease`:** no identifier of a worker number has a time at or after `reserved_until`. Every statement keeps this rule by itself, in one step.

| Statement | What it does | Why it is safe |
|---|---|---|
| Acquire | Takes the row with the oldest `reserved_until` that has passed; sets it to now + 60 s; returns the **old** value as the start of the new window | `FOR UPDATE SKIP LOCKED` gives different rows to nodes that ask together |
| Renew | `reserved_until = greatest(reserved_until, now + 60 s)` if the epoch is still ours | Never moves back; a late or repeated message does no harm |
| Release | `reserved_until = least(reserved_until, last used + 1 ms)`, epoch + 1 | Runs only after the generator is sealed; the new epoch stops renewals that are still on their way |

`RETURNING old.reserved_until, new.reserved_until` needs PostgreSQL 18. In older versions the old value has to come from the locked sub-query.

The times are those of the *database's* clock, taken with `clock_timestamp()`. If that clock jumps ahead, it gives a number away too early; the new window still starts where
the old one ends, so there is no duplicate. If it jumps back, free numbers look occupied for a while.

**`number_series`** needs one statement: add the size, return the old and the new value. The row lock puts the nodes in order.

Both tables have a fill factor of 50. A row is updated again and again, and with free room on its page the new version stays on the same page and touches no index.

## What must not be lost
A confirmed write to these tables is a promise to the world. So:
- `synchronous_commit` stays on, and a synchronous standby confirms each commit. With about one write every three seconds for three nodes, the cost is nil.
- After a restore from a backup, both tables are *behind* reality. The [runbook](15-runbooks.md) says how to move them forward before any node starts.

## Identifiers as primary keys elsewhere
A B-tree keeps its keys sorted. A key that is larger than all others always goes to the last leaf page, which is in memory anyway. A random key goes to any
page, so with a large table nearly every insert reads a page, changes one entry, and later writes the whole page back, plus a copy of it to the write-ahead log.

[The capacity page](14-capacity-and-performance.md) shows what we measured, and [decision 0008](adr/0008-ordered-keys-for-large-tables.md) what follows from it. Two hints
for tables that use these identifiers:

- **No index on `created_at`** is needed for "newest first" or "since ten o'clock". `GET /v1/boundaries?at=…` gives the lowest identifier of a moment, and
  `WHERE id >= …` uses the primary key.
- **Partition by range of the identifier**, and old partitions can be dropped by age, although no column holds the age.
- In a store that spreads rows by *range* of the key (HBase, Spanner, CockroachDB), an ordered key sends every insert to the same machine. There, put a hash of the
  key in front, or use the public code's permutation. In a store that spreads by *hash* (Cassandra, DynamoDB), order does no harm.
