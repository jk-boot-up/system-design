# Payment system

Take card payments for many merchants through an outside provider, keep double-entry books, pay the merchants out. The hard part is not the number of payments. It is that **a charge can happen although its answer never arrives**, and that nobody may be charged twice or not at all because of it.

Java 25, Spring Boot 4.2, PostgreSQL 18, Kafka 4.1. The card provider is simulated and misbehaves on demand.

**[Watch the animation](design/walkthrough/index.html)** · [Design documents](design/README.md) · [Interview guide](design/16-interview-guide.md) · [Decisions](design/adr/README.md) · [Measured numbers](tests/performance/results.md) · [Status](STATUS.md)

## Run it

You need Docker with 4 GB and, for tests and load, JDK 25 ([prerequisites](PREREQUISITES.md)).

```
./run.sh up        # build and start; at most 2.0 GB of memory
./run.sh demo      # the story in the terminal, every claim checked
./run.sh test      # unit tests, and tests on real PostgreSQL and Kafka
./run.sh load      # a minute of load, then both sides' books are compared
./run.sh measure   # the comparisons behind the decision records
./run.sh down      # remove everything, data too
```

Then open **http://localhost:20480**. The demo shop has a card field from the provider, a button that presses Pay twice, and shows the ledger lines of the payment. The test card decides what goes wrong:

| Card ends with | What the provider does |
|---|---|
| 4242 | Approves |
| 0002 | Declines |
| 0010 | Approves, but answers after we have given up |
| 0028 | Takes the money and never says so; only the daily report knows |
| 0036 | Sends webhooks three times each, newest first |
| 0044 | Reports one cent less than was captured |
| 0051 | Refuses refunds |
| 0069 | Every direct answer is an error; only the webhook tells the truth |

## How it works, in five sentences

A request is written down as an operation and committed before the provider is called. The operation's id is the provider's idempotency key, so the call can be repeated by anybody at any time without moving money twice. An outcome may come from the answer, from recovery, from a webhook or from the daily report; all go through one method, and the first one counts. In one transaction it changes the payment, writes a journal whose lines add up to zero, and stores an event for Kafka. Once a day the books are compared with the provider's report: what can be repaired is repaired, the rest is put into a suspense account for a person.

## What runs on this computer and what does not

| Runs here | |
|---|---|
| Two payment nodes, PostgreSQL, Kafka, provider, shop | 2,048 MB of limits together |
| Double presses across nodes, a killed node, lost answers, an outage of the provider, reversed webhooks, reconciliation | In `./run.sh demo`, checked |

| Does not run here | Why not | What stands in for it |
|---|---|---|
| A real card provider | Needs a contract, an audit and real money | `provider-simulator`: same promises (keys, signatures, report), more trouble. Its books are in memory and are gone after a restart |
| Payouts to a bank | The same | A payout books the journal; no file goes to a bank |
| A synchronous standby in another zone, and a failover | A second PostgreSQL would fit, a second zone would not; on one disk the test would prove little | Described in [deployment](design/03-deployment.md) and the [runbook](design/15-runbooks.md); not rehearsed |
| Kafka with three brokers | 3 × 512 MB is three quarters of what is left for everything | One broker; the outbox does not depend on their number |
| Ten years of ledger | 2 million payments a day make terabytes, see the [arithmetic](design/14-capacity-and-performance.md) | Balances measured over up to a million lines |
| Kubernetes | No cluster here | Manifests with two overlays; both render |

## Folders

```
services/payment-service       API, state machine, ledger, recovery, webhooks, reconciliation, outbox
services/provider-simulator    card provider with test cards for every kind of trouble
services/demo-shop             a merchant's shop
deploy/                        Docker Compose, Kubernetes
tests/e2e, tests/performance   story and smoke test, browser check, load test
design/                        documents, decision records, animation
```

Host ports, on `127.0.0.1` only: shop 20480, payment nodes 20481 and 20482, provider 20490, PostgreSQL 20432, Kafka 20492.
