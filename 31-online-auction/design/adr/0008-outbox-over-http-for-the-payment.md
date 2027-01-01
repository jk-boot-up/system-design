# 0008 An outbox and signed HTTP for the payment

## Context
After the end, the winner must be charged once: not never, and not twice. The payment runs in another service with its own database, and behind that is another company.
No transaction reaches across those borders.

## Options

| Option | What it costs |
|---|---|
| Call the payment inside the closing transaction | The row lock is held for seconds. If the process dies after the charge, the auction is open again but the money is gone |
| Call it after the commit, without a record | A crash between the two means that nobody ever pays |
| Outbox and Kafka or RabbitMQ | Durable and good for many readers. Another 300 to 1,000 MB here and another system to run, for one reader |
| **Outbox and HTTP** | A table and a relay of about 60 lines. The relay must repeat, wait and take turns between nodes |

## Decision
The order is saved in the `outbox` table in the closing transaction. A relay on every node takes due entries for 30 seconds, sends them with a signature over time and body, and deletes them after a 2xx answer.
Otherwise it waits 1, 2, 4 … seconds, up to five minutes, and never gives up.

This delivers **at least once**. The receiver makes it once: the number of the auction is the primary key of a settlement, and the charge uses the key `auction-<number>` at the provider, the same for every attempt.

Outbid notices use the same table, but are written into the `notice` table by the relay itself.

## Consequences
- The auction ends on time even if the settlement service is down for a day.
- An order that is refused for good (another amount for the same auction) stays in the outbox and raises the age metric until a person looks. That is wanted: it is money.
- There is no order between entries. None is needed, because each settlement is on its own, and notices carry a number.

## When to choose differently
With three or more readers of "auction ended" (search, statistics, fraud), publish it to a log and let each read at its own speed. The outbox stays; only the relay's target changes.
