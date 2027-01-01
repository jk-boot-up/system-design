# 14 Capacity and performance

## From users to load

| Step | Arithmetic | Result |
|---|---|---|
| Payments | assumed: 20 million shoppers, each pays every ten days | 2,000,000 a day |
| Average | 2,000,000 / 86,400 s | 23 a second |
| Peak | ten times the average: evenings and sales | 230 a second |
| Provider calls at the peak | 230 × 2 | 460 a second |
| Commits at the peak | 230 × 3, and 460 webhooks of one commit each | 1,150 a second |
| Calls open at the same time | 460 a second × 0.3 s at a real provider | 138 |
| Limit of open calls | 3 nodes × 64 | 192: enough, with little to spare when a node is missing. 4 nodes at the peak |

The last two lines use Little's law: what is open equals rate times duration. They matter more than requests a second. When the provider needs 1 s instead of 0.3 s, 460 calls are open and our limit of 192 is reached: the rest stays `PENDING` and recovery does it. That is how the design bends and does not break.

## Storage

Measured after the load test, tables and indexes together, for each payment with two operations, one journal of three lines and some refunds:

| | Bytes for each payment | At 2 million a day |
|---|---|---|
| Payment, operations, journals, lines | 2,150 | 2,000,000 × 2,150 = 4.3 GB a day, 1.6 TB a year |
| Webhook events, kept for 30 days | 957 | 2,000,000 × 957 × 30 = 57 GB, constant |
| Events in Kafka, 7 days, three copies | 2 events of about 500 bytes (estimated) | 2,000,000 × 1,000 × 7 × 3 = 42 GB |

Ten years of books are 16 TB. Only the last months are needed for work; older partitions of the journal move to cheaper disks or into files.

Bandwidth is no subject: 230 requests a second of about 2 kB in and out are half a megabyte a second.

## What was measured on one laptop

Two nodes, PostgreSQL, Kafka, the provider and the load generator share one laptop that had other work too; the whole story is in [results](../tests/performance/results.md).

| Shoppers at once | Payments a second | p50 | p95 | p99 |
|---|---|---|---|---|
| 8 | 62.1 | 97.7 ms | 239.2 ms | 473.5 ms |
| 32 | 46.9 | 443.4 ms | 1417.8 ms | 2302.3 ms |
| 128 | 105.8 | 612.2 ms | 2991.5 ms | 4357.9 ms |

About 60 ms of each payment are the simulated provider. The best rate was 106 payments a second with 128 shoppers. **The objective of 99 percent below 100 ms without the provider was not reached on this laptop under load**, and the peak of 230 a second was not reached either.

One payment cost 70 ms of processor time over all containers. The peak would need 230 × 0.070 s = 16.2 processors at full use, or 29 at the 55 percent that the autoscaler aims for, database and Kafka included. This is an extrapolation from a small, busy machine, not a measurement.

## The bottleneck, and what comes after it

1. **Here: processor time.** About thirty round trips to the database for each payment, each with parsing on both sides. First remedies: join the reads at the start of a request, cache the merchant for a minute, log less.
2. **Next: commits.** Each waits for the disk, and with a synchronous standby for a network round trip of a millisecond or so. Commits of many connections share one disk write, so the rate can grow while each one waits.
3. **Not the ledger.** Booking without a shared balance reached 2,539 a second on this laptop's PostgreSQL. With a shared balance row it was 540, and that row would have been the limit for the whole company.
4. **Not the relay.** It sends up to 500 events in a batch; the outbox was empty within a second or two after each run.

## Ten times more: 2,300 payments a second at the peak

- About 11,500 commits a second. One large primary with fast local disks is at its limit here; measure before you promise it.
- Process webhooks for operations that are already resolved in batches: that removes 4,600 commits a second, as most webhooks tell us what we know.
- Partition `journal_line`, `operation` and `webhook_event` by month. Move reads of merchants to a replica, with the lag shown.
- Connections through a pooler (PgBouncer in transaction mode). Our advisory locks are bound to transactions, so this works.
- The report has more than 20 million rows a day, one for each capture and refund. `ReconciliationService` reads it into memory; that has to become a stream in slices of some thousand rows, each with its own transaction. The unique reference already makes this safe.

## A hundred times more: 23,000 a second

- **Shard by merchant.** Everything in one transaction (payment, operation, its lines, the event) belongs to one merchant, so no transaction crosses a shard. 16 shards with 1,440 payments a second each.
- Platform accounts (`fee_revenue`, `provider_receivable`, `bank`) exist once in every shard. The company's number is a sum over 16, a little old, which is fine for a report.
- One very large merchant gets a shard of its own. It still has no hot row when booking.
- Operation ids carry the shard, so that a webhook finds its way without asking all of them.
- The relay, recovery and reconciliation run for each shard. Their locks are already inside the database they work on.
- What does **not** change: the three steps, the one door, the rule that lines add up to zero. They are not about scale.
