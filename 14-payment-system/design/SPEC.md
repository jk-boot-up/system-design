# Specification: a payment system

A company takes card payments for many merchants. It asks an outside card provider to move the money, keeps books about it, and pays the merchants. The provider is reached over a network, and this one fact makes the problem hard: **a request can be carried out although its answer never arrives.** Everything below follows from it.

## 1. Words

| Word | Meaning here |
|---|---|
| Merchant | A shop that uses this system to be paid |
| Provider | The outside company that talks to card networks and banks. Simulated in this repository |
| Authorization | The shopper's bank reserves an amount. No money moves |
| Capture | The reserved money is taken. Now money moves |
| Operation | One thing we ask the provider to do: authorize, capture, void or refund |
| Ledger | Our books: an append-only list of journals. The lines of a journal add up to zero |
| Settlement report | The provider's daily file of what it really moved |
| Break | A difference between that file and our books |
| Suspense | The ledger account that holds money nobody can explain yet |

## 2. What it does

| Id | Requirement |
|---|---|
| F1 | Take a payment: authorize and capture in one request, or authorize now and capture later (also a part of the amount) |
| F2 | Void an authorization; refund a capture once or in parts, never more than was captured |
| F3 | Every request that changes something carries an `Idempotency-Key`. The same key gives the same payment, however often and wherever it is sent |
| F4 | When the provider gives no certain answer, say so (`202`), and find out later without anybody's help |
| F5 | Accept the provider's webhooks late, repeated and in any order |
| F6 | Write every movement of money into a double-entry ledger, in the same transaction as the change of the payment |
| F7 | Tell a merchant the balance, and pay it out, never more than there is |
| F8 | Compare every day with the settlement report: repair what the report can answer, show the rest to a person |
| F9 | Publish an event for every change, for receipts, analytics and shops |

## 3. What must always be true

These are the invariants. Each is enforced where it cannot be forgotten, and each has a test.

| Id | Invariant | Enforced by |
|---|---|---|
| I1 | The lines of every journal add up to zero, for each currency | `Journal` cannot be constructed otherwise; a constraint trigger checks at commit |
| I2 | A fact is booked once | `journal.source_key` is unique (`capture:<operation id>`) |
| I3 | One key, one operation | Unique constraint on merchant and key |
| I4 | One operation moves money at most once | Its id is the provider's idempotency key, on every attempt |
| I5 | Refunded and pending refunds together never exceed the captured amount | Row lock and `PaymentState`; a check constraint repeats it |
| I6 | The ledger is never changed, only added to | Triggers refuse `UPDATE`, `DELETE`, `TRUNCATE` and late lines |
| I7 | A payout never exceeds the balance | The account row is locked while deciding |
| I8 | "We do not know" is never stored as "failed" | `Answer.Unknown` is a type of its own; only a certain answer reaches the books |
| I9 | The balance of suspense equals the sum of the open breaks | Audit query, run by the smoke test and after each ledger test |

## 4. How good it has to be

| Property | Target | Reason |
|---|---|---|
| Durability | No acknowledged payment is lost | `synchronous_commit` stays on; a second copy in another zone |
| Availability of taking payments | 99.95 percent a month: 21.6 minutes | A shop that cannot be paid loses the sale |
| Response time without the provider's part | p99 below 100 ms at normal load | The provider needs hundreds of milliseconds; we should not be noticed |
| Unknown outcomes resolved | 99 percent within a minute, all within a day | Recovery, then webhook, then report |
| Consistency | Strong for payments, ledger and payouts; seconds behind for events | Money decisions read the truth, reports may wait |

99.95 percent of 30 days: 30 × 24 × 60 × 0.0005 = 21.6 minutes.

## 5. Rules of the state machine

A payment is created `AUTHORIZING`. Names that end in -ING mean that the provider was asked and has not given a certain answer; a payment can be there for hours and that is not an error. The full diagram is in [07](07-state-diagrams.md).

- Capture and void need `AUTHORIZED`. While one of them is under way neither can start again.
- A refused capture or void goes back to `AUTHORIZED`: nothing has happened.
- A refund reserves its amount when it is requested, not when it is answered. Several partial refunds may be under way together.
- An authorization that is older than five minutes and was never seen by the provider ends as `DECLINED` with `authorization_expired`. The shopper has left; reserving money for them now would surprise them.
- A declined payment stays declined. Another try is a new payment with a new key.

## 6. Rules of the books

Amounts are whole numbers in the smallest unit of the currency. A debit is positive, a credit negative.

| Fact | Debit | Credit |
|---|---|---|
| Capture of 100.00 with a fee of 3.20 | provider receivable 100.00 | merchant payable 96.80, fee revenue 3.20 |
| Refund of 100.00 | merchant payable 100.00 | provider receivable 100.00 |
| Settlement of that capture, provider's fee 1.30 | bank 98.70, provider fees 1.30 | provider receivable 100.00 |
| Payout of 96.80 | merchant payable 96.80 | bank 96.80 |
| Report has one cent less than we booked | bank 99.99 (before fees), suspense 0.01 | provider receivable 100.00 |

An authorization is not booked: nobody owes anybody anything yet. Our fee is a share plus a fixed part (here 2.9 percent and 0.30), rounded half to even, and never more than the payment. A refund does not give the fee back; a refund after a payout can make the merchant's balance negative, which is a debt to us and shows as one.

## 7. What can go wrong, and what then

| Failure | What the system does |
|---|---|
| The shopper presses twice, or the shop repeats a request | The unique key finds the operation; no second call |
| The provider's answer is lost or late | `202`, the payment waits; recovery repeats the same command with the same key |
| The provider is away | Orders are still taken; recovery works them off with growing, randomised pauses |
| The provider is slow | At most 64 calls are open on each node; more wait in the database, not in memory |
| Our process dies at any point | The operation was committed before the call; another node takes it over |
| A webhook comes before the answer, three times, after a newer one | The first to arrive changes the state, the others find the operation resolved |
| A webhook says the opposite of what we know | It is kept as `CONFLICT`, nothing changes, an alert fires |
| Every way to an answer fails | The operation is parked, never failed; the daily report resolves it |
| The report differs from the books | The money goes to suspense, a break is opened, a person decides |
| Kafka is away | Events wait in the outbox; payments do not notice |
| PostgreSQL is away | `503`. We refuse before the provider is asked, so repeating is safe |

## 8. Out of scope

Disputes (chargebacks), payouts over real bank rails, exchange of currencies, 3-D Secure (the bank's own check of the shopper), fraud scoring, taxes, subscriptions, and a distinction between settled and unsettled balance. The places where they would attach are named in the [interview guide](16-interview-guide.md).
