# 16 Interview guide

"Design a payment system" sounds like a question about scale. It is a question about **uncertainty**: what do you do when you do not know whether the money moved? A design for ten thousand payments a second that charges somebody twice has failed; one for ten a second that never does has not.

## Ask before you draw

| Question | Why it changes the design | Assume here |
|---|---|---|
| Do we talk to banks, or to a provider that does? | Card networks directly means certification and a vault | A provider |
| One merchant or many? | Many: balances and payouts, so a real ledger | Many |
| Who holds card numbers? | Decides half of the security part | The provider |
| How many payments a day? Peaks? | One database or several | 2 million a day, peak ten times the average |
| May a payment be "not known yet" for the shopper? | If not allowed, you would have to lie sometimes | Yes, and we say so |
| Refunds, partial captures, currencies? | State machine and money type | Yes, several currencies without exchange |
| What do finance and auditors need? | Append-only books, daily comparison | Both |

## The estimate

2,000,000 payments a day / 86,400 s = 23 a second on average; ten times that at the peak: **230 a second**. Each payment makes 2 calls to the provider and 3 commits, so 460 calls and 690 commits a second at the peak. One PostgreSQL primary does that. Say it aloud: *this is not a sharding problem, it is a correctness problem.* The storage arithmetic is in [14](14-capacity-and-performance.md).

## A plan for 45 minutes

| Minutes | Do |
|---|---|
| 0–5 | Questions, scope, and the sentence "the hard part is an answer that never comes" |
| 5–10 | Estimate; conclude one database |
| 10–15 | API with `Idempotency-Key`; 201, 202 and what a shop does with each |
| 15–25 | The picture, and the three steps: intention, call, outcome. Draw the two crash points |
| 25–32 | Ledger: one capture as three lines; why append-only; balance without a hot row |
| 32–38 | Webhooks, recovery, daily report: four sources, one door |
| 38–43 | Races: double press, two refunds, payouts. Failure of provider, Kafka, database |
| 43–45 | What you left out, and what you would measure first |

## The core trade-off

You can write before you ask, or ask before you write. Ask first, and a crash leaves a charge that nobody knows of. Write first, and a crash leaves a question that somebody can answer later. The second costs a commit and the honest state "not known". Everything else, recovery, the webhook inbox, the report, is there to answer such questions.

## Deep dives

**How do you get exactly once?**
You do not get it from the network. You get at-least-once delivery from the stored intention and recovery, and an effect that happens once from the provider's idempotency key. On our side the first outcome that takes the row lock is applied and the others find the operation resolved. Each half alone is useless.

**What if two requests with one key arrive in the same millisecond on two nodes?**
Look-then-insert has a gap. A unique index does not: the second insert waits for the first transaction to end. Then it reads the winner's row and answers with that. No distributed lock is needed, and a lock in Redis would be weaker: it can expire while its holder is still working.

**A timeout. Do you retry?**
Yes, with the same key. With a new key it would be a second payment. If the provider does not support keys, look up first, accept a remaining window, and close it with the report.

**Why a ledger and not a balance column?**
A column tells you what the balance is. A ledger tells you why. With lines that add up to zero a mistake cannot hide on one side, and history can be rebuilt. There is also a performance reason: one column for our fee income would be a row that every payment locks. [ADR 0001](adr/0001-ledger-of-journals.md) has the measurement.

**Then how do you read a balance quickly?**
Checkpoint plus newer lines. The catch is "newer": line ids are given out before the commit, so a line with a small id can appear late and be missed for ever. Cut at the oldest running transaction. This is a good moment to show that you have thought about concurrency and not only about boxes.

**Which isolation level?**
Read committed with explicit row locks. Each decision depends on one row: a payment for refunds, an account for payouts. Lock it, read, decide. Serializable would also be right and has to be retried under contention; the measured comparison is in [ADR 0004](adr/0004-read-committed-with-row-locks.md).

**Webhooks arrive out of order. How do you sort them?**
You do not. Store them as facts about one operation, and order stops mattering. If you copy the event's status into the payment, a late "authorized" takes a captured payment back.

**The report says something else than your books. Who is right?**
About the bank account, the report: that is the money that arrives. About what we owe the merchant, our books. The difference goes to a suspense account and to a person. Changing our books silently to fit the file is the wrong answer.

## Follow-up questions

| Question | Answer in short |
|---|---|
| The provider is down for an hour | Keep taking orders as `202` up to a limit, or use a second provider for **new** payments. Never send a pending one to the other provider: the first may have done it |
| A second provider | A router chooses by currency, price and health at the start and writes the choice into the operation. Tokens are per provider, so you need your own vault or network tokens |
| Disputes | A new operation type that the provider starts: debit merchant payable, credit receivable, plus a fee; a deadline for evidence. It arrives as a webhook; today it is stored as `UNMATCHED` |
| Merchant's money that the provider has not paid us yet | Split payable into pending and available, and move it when the settlement is booked. Without this a payout is a loan |
| Ten times the load | Bigger primary, group commit, partition the journal by month. See [14](14-capacity-and-performance.md) |
| A hundred times | Shard by merchant: payment, operation, lines and outbox of one merchant stay together. Platform accounts exist once for each shard and are summed |
| One merchant with half of the traffic | Its lines need no hot row, so booking is fine. Payouts lock its account for milliseconds. Give it a shard of its own when it needs one |
| Several regions | One home region for each merchant. Two regions that may both pay out one balance need consensus for each payout, or a split allowance |
| Exactly-once in Kafka? | Kafka's transactions cover Kafka. The gap between PostgreSQL and Kafka stays, so the outbox stays |
| How do you test it? | A provider that misbehaves on demand, killed processes, random sequences with fixed seeds, and after every test five questions to the books |

## Common mistakes

- Treating a timeout as a failure, and offering "try again" with a new key.
- Holding a database transaction open during the call to the provider.
- An idempotency key in a cache with an expiry, checked with "get, then set".
- `double` for money, or an amount without its currency.
- Updating the status from the newest webhook.
- Sending to Kafka after the commit and hoping.
- Forgetting reconciliation. It is the only part that notices when all the others are wrong.
- Starting with shards and services for 230 payments a second.
- Storing card numbers "encrypted" to be flexible.

## Try it here

`./run.sh up`, open `http://localhost:20480`, choose the card that answers too late, and watch the payment stay `AUTHORIZING` until recovery finds out. Then `./run.sh demo` for the killed node and the repaired day.
