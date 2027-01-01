# ADR 0006: One database, an outbox to Kafka

## Context

When a payment is captured, three things have to be true together: the payment says so, the ledger has the journal, and others hear about it. The first two are ours. Kafka is another system with its own commit.

## Options

| Option | Worst moment | What it costs |
|---|---|---|
| Commit, then send to Kafka | We die in between: captured, and no receipt, for ever | Nothing |
| Send, then commit | We roll back: a receipt for a payment that does not exist | Nothing |
| Payment service and ledger service, connected by events | Between the two a payment is paid and not booked | A second database, a second outbox, and a daily comparison between our own halves |
| Read the database's change log (change data capture) | Safe | One more platform to run; the events have the shape of our tables, so a column rename breaks the consumers |
| **Everything in one PostgreSQL transaction, with an outbox table and a relay** | We die after sending: the event comes twice | One insert and one delete for each event, a tenth of a second of delay |

## Decision

One service, one database, an `outbox` table. A relay reads 500 rows in the order of their ids, sends them, waits for Kafka's confirmation and deletes them. An advisory lock keeps it to one relay at a time: two would mix the order of a payment's events. The Kafka key is the payment's id.

Kafka and not a simple queue, because several consumers read the same events at their own speed and can read them again, and because a key keeps its order.

## Consequences

- When Kafka is away, payments do not notice. A test runs the relay against a dead address; the rows stay.
- Consumers see events at least once and must drop repeats by `event-id`. There is no way to spare them this.
- One relay is a limit. It sends in batches, so the limit is far away; when it is reached, split the outbox by a hash of the key and give each part its own lock.
- The ledger cannot be scaled apart from the payments. [14](../14-capacity-and-performance.md) shows when this begins to matter.

## When to choose differently

Make the ledger a service of its own when several products write to it (cards, wallets, loans), each with its own team. Then its API should take whole journals with a source key, and payments send them through their outbox. Use change data capture when you cannot change the application, or when tables are exactly what the consumer wants, as for a data warehouse.
