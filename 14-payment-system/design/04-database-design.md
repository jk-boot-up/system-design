# 04 Database design

PostgreSQL 18, one schema, made by Flyway (`V1__payments_and_ledger.sql`). The constraints are not decoration. They hold when the code has a bug, and when somebody opens a SQL prompt at three in the morning.

## Tables

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--tables.dark.svg">
  <img alt="Tables diagram" src="diagrams/database-design--tables.light.svg">
</picture>

`outbox` and `webhook_event` stand alone: both are lists of messages.

## The idempotency key is a column, not a table

The merchant's key sits in the operation it started, with a unique constraint on `(merchant_id, idempotency_key)`. The usual design has a separate table with "in progress", "done" and a stored response, and then needs rules for a process that dies in between. Here key and operation are one row: there is no in between. A repeated request finds the operation and reports its present state. The hash of the request catches a key that is reused for something else.

## Indexes, each with its query

| Index | For |
|---|---|
| `operation (merchant_id, idempotency_key)` unique | Every write request |
| `operation (next_attempt_at) WHERE status = 'PENDING' AND next_attempt_at IS NOT NULL` | Recovery, twice a second on every node. Partial: it holds only open work, a few dozen entries among millions of rows |
| `operation (payment_id) WHERE type IN ('CAPTURE','VOID') AND status = 'PENDING'` unique | A second defence: capture and void exclude each other |
| `journal_line (account_id, xid) INCLUDE (amount_minor)` | Balances, from the index alone |
| `payment (merchant_id, id DESC)` | A merchant's latest payments; ids are UUID version 7 and sort by time |

## Locks and isolation

Everything runs in `READ COMMITTED` with explicit row locks ([ADR 0004](adr/0004-read-committed-with-row-locks.md)).

- **Every writer of a payment locks its row before anything else.** One lock, always first: no deadlock between two writers of a payment.
- **A payout locks the merchant's account row** and only then reads the balance. The lock is `FOR NO KEY UPDATE`. With `FOR UPDATE` it would block every capture of that merchant, because each new ledger line takes a `KEY SHARE` lock on its account through the foreign key. A test holds the lock and lets a capture pass.
- **Recovery** takes rows with `FOR UPDATE SKIP LOCKED`, and moves `next_attempt_at` forward as a lease.

## A journal that adds up

Three guards: the Java type cannot be built unbalanced; a deferred constraint trigger recounts when the transaction commits; a line can only join a journal of its own transaction, so a finished journal cannot grow. `UPDATE`, `DELETE` and `TRUNCATE` on the ledger raise an error. A mistake is corrected by another journal, and both stay visible.

## A balance without a hot row

Every payment touches the account `fee_revenue:EUR`. If its balance were a column, every payment in the company would wait for the same row. So no balance is stored when booking. A balance is computed: **checkpoint plus the lines after it.**

"After it" is where this usually goes wrong. The obvious cut is the line's id: remember the largest id, add everything above. But ids are handed out when a line is inserted, not when it is committed:

| Time | Transaction A | Transaction B | Checkpoint |
|---|---|---|---|
| 1 | inserts line 101, still open | | |
| 2 | | inserts line 102, commits | |
| 3 | | | sums what it sees, up to id 102 |
| 4 | commits line 101 | | line 101 is below 102 and is never counted |

Instead every line stores the id of its transaction, and the checkpoint cuts at `pg_snapshot_xmin`: the oldest transaction that was still running. Everything below that horizon is finished; everything that commits later is at or above it. The test `aCheckpointDoesNotLoseATransactionThatCommitsLate` plays exactly this table.

The price: transaction ids belong to one database cluster. After a dump and restore into a new one they mean nothing, and the restore needs the step in [runbook "Restore from a dump"](15-runbooks.md). Physical copies (standby, point-in-time recovery) keep them.

## Growth and retention

`journal`, `journal_line` and `operation` only grow; measured sizes for each payment are in [14](14-capacity-and-performance.md). `webhook_event` can be deleted after 30 days, longer than the provider repeats itself. `outbox` is empty most of the time; its rows live for a fraction of a second, so its table is vacuumed after every 1,000 dead rows. At a few hundred million lines `journal_line` is partitioned by month; checkpoints make old partitions unnecessary for balances.
