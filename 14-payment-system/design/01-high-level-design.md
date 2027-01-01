# 01 High-level design

## The picture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--the-picture.dark.svg">
  <img alt="The picture diagram" src="diagrams/high-level-design--the-picture.light.svg">
</picture>

There is one service and one database on purpose. A payment, its ledger lines and its event have to change together or not at all. In one PostgreSQL transaction that is one word, `COMMIT`. Spread over a payment service and a ledger service it becomes a distributed transaction or a saga, with new states between "paid" and "booked" that somebody has to explain to an auditor. [ADR 0006](adr/0006-one-database-outbox-to-kafka.md) says when that changes.

## The central idea: three steps, and only two of them are ours

1. **Write the intention.** A transaction stores the payment and an operation row in state `PENDING`, then commits. The operation's id is a fresh UUID.
2. **Ask the provider.** No transaction and no database connection is held. The operation's id goes along as the provider's idempotency key.
3. **Write the outcome.** A transaction locks the payment, resolves the operation, moves the state machine, books the journal and stores the event.

Step 2 cannot be made atomic with our database; no isolation level reaches into another company. What we can do is make step 2 repeatable. Whatever happens after step 1, a crash, a timeout, a lost packet, somebody can look at the `PENDING` row and send the same command with the same key. If the provider had done it, it returns the old answer; if not, it does it now. That is what "exactly once" means here: **delivery at least once, an effect that happens once.**

## Four ways to learn the truth, one door

An outcome can come from the call itself, from recovery, from a webhook or from the daily report. All four end in `OutcomeApplier.apply`. It takes the payment's row lock and looks at the operation: if it is still pending, this outcome is applied; if it is resolved, nothing happens. So the four sources need not know about each other, may arrive in any order and may repeat themselves.

They are also ordered by how much they need to work. The call needs the network now. Recovery needs it within hours. The webhook needs the provider to reach us. The report needs one file a day. Each catches what slipped through the ones before.

## The parts

| Part | Its work | Why it is separate |
|---|---|---|
| Payment API | Validation, merchant keys, idempotency | |
| State machine (`PaymentState`) | Which step is allowed, what is reserved | Pure code; 20,000 random lives are tested in under a second |
| Bookkeeping (`Bookkeeping`, `Journal`) | Which accounts a fact touches | An accountant can read one file |
| Provider gateway | HTTP, time limit, limit on open calls | The only place that knows the provider's format |
| Recovery | Repeats operations that are due | Runs on every node; `SKIP LOCKED` shares the rows |
| Webhook inbox | Signature, repeats, outcome | Answers in milliseconds, so the provider's queue stays short |
| Outbox relay | Events to Kafka in order | One active at a time, by an advisory lock |
| Reconciliation | Compares, repairs, books settlement, opens breaks | Runs once a day, can be repeated at any time |
| Checkpoints | Fold old ledger lines into one number for each account | Keep reading a balance fast without a hot row |

All of them are in one deployable. The background parts are threads, not services: they need the same tables and the same code, and separating them would buy only a second thing to deploy. They could be moved into their own deployment with two switches (`RECOVERY_ENABLED`, `OUTBOX_ENABLED`) when their load begins to disturb the API.

## The provider simulator and the shop

The **provider simulator** keeps the one promise that matters, one key moves money once, and breaks every other courtesy on demand. The test card decides how: answers after four seconds, an error for a capture that did happen, webhooks three times and newest first, a report that is one cent short. The **demo shop** shows the trust boundaries in a real browser: its page contains the provider's card field in a frame it cannot read, its server alone holds the merchant key, and prices come from the server.

## What it costs

- A payment writes about 12 rows and commits three times. A balance column would write less; [ADR 0001](adr/0001-ledger-of-journals.md) has the comparison.
- A shop has to understand `202`. There is no way round it: the honest answer to "was I paid?" is sometimes "not known yet".
- One primary database limits writes. [14](14-capacity-and-performance.md) shows how far that goes and what splits first.
