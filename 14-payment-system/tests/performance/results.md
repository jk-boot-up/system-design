# Measured performance

## Where and how

| | |
|---|---|
| Machine | Apple M-series laptop, 8 cores, 8 GB. Docker has 4 virtual processors and 4 GB |
| Stack | `./run.sh up`: two payment nodes (352 MB each), PostgreSQL (384 MB, durable commits), Kafka (512 MB), provider simulator. The load generator runs on the same laptop |
| Other work | **Not a quiet machine.** Builds of other projects ran at the same time. Expect better numbers on your own |
| Command | `./run.sh load 32 60` (shoppers, seconds), after 30 s of warm-up; also with 8 and 128 shoppers for 40 s |
| Load | Closed loop: a shopper pays (authorization and capture), then with 5 percent the same request again, with 10 percent a partial refund, with 50 percent a read. Half of the requests go to each node |
| Provider | The simulator waits 15 to 45 ms in each call. A payment has two calls, so about 60 ms of every payment are the provider's |

## 32 shoppers, 60 seconds

| Request | Count | Per second | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|
| pay | 2836 | 46.9 | 443.4 | 1417.8 | 2302.3 |
| pay, pressed again | 148 | 2.4 | 76.0 | 461.8 | 628.4 |
| read | 1348 | 22.3 | 59.6 | 390.6 | 816.9 |
| refund | 289 | 4.8 | 282.2 | 1029.7 | 1662.4 |
| all | 4621 | 76.4 | | | |

Answers: `{pay 201=2762, pay 202=74, pay, pressed again 200=146, pay, pressed again 202=2, read 200=1348, refund 201=289}`.

## 8 shoppers, 40 seconds

| Request | Count | Per second | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|
| pay | 1867 | 62.1 | 97.7 | 239.2 | 473.5 |
| pay, pressed again | 101 | 3.4 | 6.0 | 56.7 | 85.8 |
| read | 933 | 31.0 | 4.0 | 28.0 | 58.3 |
| refund | 170 | 5.7 | 54.4 | 149.0 | 244.7 |
| all | 3071 | 102.1 | | | |

## 128 shoppers, 40 seconds

| Request | Count | Per second | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|
| pay | 3263 | 105.8 | 612.2 | 2991.5 | 4357.9 |
| pay, pressed again | 147 | 4.8 | 105.0 | 1327.1 | 3879.2 |
| read | 1646 | 53.4 | 74.7 | 1168.9 | 2083.3 |
| refund | 331 | 10.7 | 316.0 | 2176.1 | 3527.1 |
| all | 5387 | 174.7 | | | |

Answers: `{pay 201=3249, pay 503=14, pay, pressed again 200=145, pay, pressed again 503=2, read 200=1642, read 404=3, read 503=1, refund 201=330, refund 503=1}`.

## After each run

The generator waits until no operation and no event is open, then asks the five audit questions. All three times: audit ok. The provider's own count after the last run: `{"refundedMinor":105100,"captures":10463,"capturedMinor":107398490,"operations":21956,"refunds":1028,"webhooksDelivered":19763}`.

## What limits it

Processor and memory of the containers in the middle of the run with 32 shoppers (100 percent is one processor):

| Container | Memory | Limit | Processor |
|---|---|---|---|
| kafka | 335MiB | 512MiB | 18.48% |
| payment-1 | 291.2MiB | 352MiB | 92.79% |
| payment-2 | 285.1MiB | 352MiB | 86.73% |
| postgres | 122MiB | 384MiB | 81.11% |
| provider | 142.3MiB | 256MiB | 50.93% |
| shop | 79.05MiB | 128MiB | 0.15% |

Together 330 percent of the 400 that Docker has. At 47 payments a second and everything around them this is 3.30 s / 47 = **70 ms of processor time for each payment**, all containers counted, with the reads and refunds included. The processors are the limit, not the disk and not a lock.

With 128 shoppers 18 requests got `503`: they waited three seconds for one of the ten database connections of their node. That is the intended way to say "too much". Nothing was charged without a record, and the audit afterwards was clean.

With more shoppers the response time grows first and the rate hardly follows: the sign of a saturated system in a closed loop.

## The comparisons behind the decisions

`./run.sh measure`, PostgreSQL alone, 16 connections, durable commits:

| | Per second | p50 ms | p99 ms |
|---|---|---|---|
| Three ledger lines | 2,539 | 4.9 | 21.0 |
| The same, and the balance of one shared account | 540 | 19.5 | 184.5 |

| Deciding on a balance, 8 at once | Overdrawn | Retries | Time |
|---|---|---|---|
| No lock | 200 of 200 | 0 | 971 ms |
| Account locked | 0 | 0 | 2,125 ms |
| Serializable | 0 | 2,597 | 1,553 ms |

One run each. They are discussed in decision records 0001 and 0004.
