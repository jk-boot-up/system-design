# ADR 0001: A ledger of journals, balances computed

## Context

We hold money for merchants. Two questions come every day: how much is it, and why. Some accounts, such as our own fee income, are touched by every single payment.

## Options

Measured with `./run.sh measure`: 16 connections, durable commits, one fee account shared by all, 8 seconds each, one run on a laptop that was also doing other work. Read the ratio, not the absolute numbers.

| Option | Answers "why"? | What it costs |
|---|---|---|
| Balance column only | No. An error is invisible until somebody complains | Cheapest to read |
| Lines, and a balance column updated in the same transaction | Yes | **540 bookings a second**, p99 185 ms: everybody waits for the shared row |
| **Lines only, balance computed from a checkpoint and newer lines** | Yes | **2,539 bookings a second**, p99 21 ms: 4.7 times as many. Reading a balance adds up a minute of lines |
| Event sourcing of everything | Yes, for the payment's state too | Every query needs a projection; more than the problem asks for |

2,539 / 540 = 4.7. The variant with a column also updates the merchant's row, as a real one would, so a part of the difference is that extra statement and not the waiting.

What a read costs, with a million lines in one account:

| Lines after the checkpoint | Median |
|---|---|
| 100 to 10,000 | about 8 ms, the same for all three: a fixed cost of the query, not of the summing |
| 100,000 | 10.8 ms |
| 1,000,000 | 66.9 ms |

## Decision

Double entry. Debits are positive, credits negative, every journal adds up to zero for each currency. Lines are only inserted. Once a minute finished lines are folded into `balance_checkpoint`, cut by transaction and not by line id, because a line with a small id may be committed late ([04](../04-database-design.md)).

The totals `captured` and `refunded` are also kept on the payment row. That row belongs to one payment, so it is never hot, and the audit compares it with the ledger.

## Consequences

- At the peak of 230 payments a second a minute holds 230 × 60 = 13,800 lines on the busiest account: still in the flat part of the table above.
- Errors are corrected by another journal; the history stays.
- A balance is never written, so it cannot be wrong, only slow. Checkpoints can be deleted at any time.
- A decision that depends on a balance (a payout) needs a lock of its own, [ADR 0004](0004-read-committed-with-row-locks.md).
- The checkpoint uses transaction ids, which do not survive a dump into another cluster.

## When to choose differently

A wallet where every spending needs the balance at once, and every account belongs to one person, can keep a balance column beside the lines: the row is not shared, so nobody waits. Loyalty points or quotas may not need lines at all.
