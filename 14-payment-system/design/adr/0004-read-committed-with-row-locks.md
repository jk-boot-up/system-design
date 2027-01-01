# ADR 0004: READ COMMITTED with row locks

## Context

Two kinds of decision read a value and then write something that depends on it: a refund reads what is still refundable, a payout reads a balance. If two of them read before either writes, both are allowed and money leaves twice. The balance makes it harder: it is a sum over lines, so there is no updated row on which the two would collide by themselves.

## Options

Measured with `./run.sh measure`: 200 accounts with 1,000 each, and for each of them eight payouts of 400 at the same moment. Two fit. One run.

| Option | Accounts overdrawn | Retries | Time for 1,600 decisions |
|---|---|---|---|
| READ COMMITTED, no lock | **200 of 200** | 0 | 971 ms |
| **READ COMMITTED, account row locked first** | 0 | 0 | 2,125 ms |
| SERIALIZABLE, repeated on error 40001 | 0 | 2,597 | 1,553 ms |
| A lock in Redis | not measured | | The lock can expire while its holder still works; a second system decides about money |

The unprotected variant was wrong every time, not once in a while. And serializable was **faster** here than the lock. It is not rejected for speed.

## Decision

READ COMMITTED. Each decision locks the one row it is about, before reading: the payment for captures, voids and refunds, the merchant's account for payouts. Then it reads and writes.

The reasons are what a retry means and who has to remember it:

- Serializable makes **every** transaction that takes part repeatable, also the ones that only add a ledger line, and each caller needs the retry loop. 2,597 retries for 1,600 decisions also means processor time that grows with contention. A forgotten loop is an error shown to a shopper.
- Mixed levels protect nothing: one transaction at a lower level does not take part in the check.
- A lock is visible in the code at the place where the decision is made, and waiting costs no work.

The account lock is `FOR NO KEY UPDATE`, so captures can add lines while a payout is decided.

## Consequences

- A new decision on a balance must take the lock. The type system does not enforce this; the rule is in the comments of `PayoutService` and `LedgerStore`, and the race test covers payouts only.
- A refund may make the balance negative without a lock on the account. That is allowed: it is a debt.
- Payments of one merchant do not wait for each other; refunds of one payment do.

## When to choose differently

Choose serializable when a rule spans many rows that cannot be named in advance ("no two bookings overlap", "the total of all limits stays below"), and then use it for every writer. Use a conditional update (`SET x = x - 400 WHERE x >= 400`) when the value is a column: one statement, no separate lock.
