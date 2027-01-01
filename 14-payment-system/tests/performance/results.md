# Measured performance

## Where and how

| | |
|---|---|
| Machine | Apple M-series laptop, 8 cores, 8 GB. Docker has 4 virtual processors and 4 GB |
| Stack | `./run.sh up`: two payment nodes (352 MB each), PostgreSQL (384 MB, durable commits), Kafka (512 MB), provider simulator. The load generator runs on the same laptop |
| Other work | No other builds; the desktop was in normal use. An earlier run beside many builds reached a third of this with 32 shoppers, so the numbers depend on a quiet machine |
| Command | `./run.sh load 32 60` (shoppers, seconds), after 30 s of warm-up; also with 8 and 128 shoppers for 40 s |
| Load | Closed loop: a shopper pays (authorization and capture), then with 5 percent the same request again, with 10 percent a partial refund, with 50 percent a read. Half of the requests go to each node |
| Provider | The simulator waits 15 to 45 ms in each call. A payment has two calls, so about 60 ms of every payment are the provider's |

## 32 shoppers, 60 seconds

| Request | Count | Per second | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|
| pay | 8900 | 148.0 | 156.5 | 414.1 | 625.5 |
| pay, pressed again | 468 | 7.8 | 13.0 | 121.1 | 212.4 |
| read | 4361 | 72.5 | 10.0 | 87.1 | 178.5 |
| refund | 906 | 15.1 | 91.0 | 286.1 | 457.5 |
| all | 14635 | 243.4 |  |  |  |

Answers: `{pay 201=8896, pay 202=4, pay, pressed again 200=468, read 200=4361, refund 201=906}`. A `202` is a payment whose answer from the provider was late; it was settled afterwards.

## 8 shoppers, 40 seconds

| Request | Count | Per second | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|
| pay | 3383 | 84.3 | 80.2 | 154.7 | 277.4 |
| pay, pressed again | 185 | 4.6 | 2.7 | 15.2 | 45.3 |
| read | 1705 | 42.5 | 2.0 | 10.5 | 30.9 |
| refund | 283 | 7.1 | 44.3 | 91.3 | 161.0 |
| all | 5556 | 138.5 |  |  |  |

All requests were answered with success.

## 128 shoppers, 40 seconds

| Request | Count | Per second | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|
| pay | 6552 | 161.1 | 570.3 | 1398.4 | 1841.5 |
| pay, pressed again | 324 | 8.0 | 133.5 | 702.3 | 1046.5 |
| read | 3326 | 81.8 | 100.4 | 513.9 | 839.4 |
| refund | 637 | 15.7 | 361.0 | 999.5 | 1377.9 |
| all | 10839 | 266.6 |  |  |  |

All requests were answered with success.

## After each run

The generator waits until no operation and no event is open, then asks the five audit questions. All three times: audit ok. The provider's own count after the last run: `{"refunds":3262,"operations":70264,"capturedMinor":344300761,"captures":33501,"refundedMinor":326200,"webhooksDelivered":63305}`. Webhooks were still on their way at that moment.

## What limits it

Processor and memory of the containers at the start of the measurement with 32 shoppers (100 percent is one processor):

| Container | Memory | Limit | Processor |
|---|---|---|---|
| kafka | 363.8MiB | 512MiB | 8.22% |
| payment-1 | 312.3MiB | 352MiB | 70.77% |
| payment-2 | 310.1MiB | 352MiB | 74.17% |
| postgres | 172.8MiB | 384MiB | 120.00% |
| provider | 187.5MiB | 320MiB | 42.43% |
| shop | 70.33MiB | 128MiB | 0.15% |

Together 316 percent of the 400 that Docker has. At 148 payments a second and everything around them this is 3.16 s / 148 = **21 ms of processor time for each payment**, all containers counted, with the reads and refunds included. It is one sample, so take it as a rough figure. The processors are the limit, not a lock.

Four times as many shoppers add only 9 percent to the rate, and the response time grows by a factor of 3.6: the sign of a saturated system in a closed loop.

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
