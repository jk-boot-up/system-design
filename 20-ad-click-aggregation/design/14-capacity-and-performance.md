# 14 Capacity and performance

## From people to machines

The starting point is one billion clicks a day. Everything below is arithmetic from that number, except where a measurement is named.

| Quantity | Calculation | Result |
|---|---|---|
| Clicks a second, average | 1,000,000,000 ÷ 86,400 | 11,574 |
| Clicks a second, peak | 11,574 × 5 | 57,870 |
| Size of a record in Kafka | measured in the load test, compressed | 72 bytes |
| Into Kafka at the peak | 57,870 × 72 | 4.2 MB a second |
| Kafka storage | 1,000,000,000 × 72 bytes × 7 days × 3 copies | 1.5 TB |
| Result rows a day | 100,000 ads active in a minute × 1,440 | 144 million |
| Result storage a day | 144 million × 100 bytes | 14.4 GB |
| Ids in memory at the peak | 57,870 × 60 × 15 minutes | 52 million |
| Memory for them | 52 million × 19.4 bytes | 1.0 GB |

A record has about 350 bytes before compression. The load test repeats the same few ads, so its records compress better than real ones might. Until real clicks are measured, plan the disks for the larger number: 7.35 TB.

**How many partitions?** One worker thread does everything for its partitions. In memory one thread judges about 500,000 to 600,000 clicks a second; reading from Kafka and parsing JSON (JavaScript Object Notation) costs more than that. The whole local stack, where Kafka, PostgreSQL, the collector and two workers
share 4 processor cores, carried 15,000 clicks a second. If one partition should carry at most 2,000 clicks a second, the peak needs 57,870 ÷ 2,000 = 29. The manifests say 64, because the number can never be changed in place, and with 64 one worker of 8 owns 8.

**How many brokers?** The bandwidth is no reason for more than three. Three are needed for three copies.

**How large must a worker be?** 1.0 GB ÷ 8 workers for the ids, twice that when half of the workers are lost, and the Java heap around it: the manifests give 2 GB.

**PostgreSQL.** Each worker writes the difference once a second. With 64 partitions and 100,000 active ads a minute, at most 100,000 rows change in a second in the worst case, if every ad gets a click every second; with a billion clicks a day an average ad of the 100,000 gets one click in 9 seconds, so at most 11,574 rows change in a second, and at the peak 57,870.
That is more than one ordinary primary likes. The answer is a longer interval: with 10 seconds between checkpoints, clicks on the same ad and minute fall together, the skew helps, and freshness goes from 1 to 10 seconds. **This is the first real bottleneck.**

## Measured on this computer

The full tables, the command and the machine are in [results](../tests/performance/results.md). In short:

| Clicks a second | Clicks sent | Group of 100: p50 | p95 | p99 | One click until the report shows it: p50 | p95 | Counted |
|---:|---:|---:|---:|---:|---:|---:|---|
| 3,000, right after the start | 60,000 | 22 ms | 629 ms | 978 ms | 949 ms | 1,827 ms | exactly |
| 5,000 | 300,000 | 13 ms | 36 ms | 94 ms | 954 ms | 1,045 ms | exactly |
| 10,000 | 300,000 | 13 ms | 35 ms | 430 ms | 799 ms | 1,039 ms | exactly |
| 15,000 | 450,000 | 13 ms | 98 ms | 713 ms | 961 ms | 1,016 ms | exactly |

- **No click was lost or counted twice** in any run. One of a hundred was sent twice on purpose, and each of these copies was found.
- A click is in the report after about one second. That is the time between two checkpoints and not the work, which is why more load does not make it slower.
- At 15,000 clicks a second a partition gets 1,875, close to the 2,000 that the calculation above allows for it.
- 1,110,120 clicks became 3,145 rows in PostgreSQL.
- The slowest one percent grows from 94 to 713 ms with the load. Senders do not notice, because they send groups in the background. A person who clicks a link is sent on after 100 ms at the latest.

## The core alone

`./gradlew benchmark`, one thread, no Kafka and no database:

| Measured | Result |
|---|---|
| Judge and count, four rounds | 493,000 to 617,000 clicks a second, 1.6 to 2.0 µs each |
| Rows in a checkpoint of 5,000 clicks on 100,000 skewed ads | 2,555 |
| Memory for one remembered id | 19.4 bytes as a fingerprint, 129 bytes as a string in a `HashMap` |
| Sketch of 53 KB, 1,000,000 clicks on 223,430 ads | mean error 80 clicks, worst 954, and none for the 50 hottest ads |
| Late clicks for a delay of 5, 15, 30, 60, 120 s (assumed traffic, see [ADR 0003](adr/0003-watermark-delay.md)) | 0.70, 0.51, 0.42, 0.35, 0.27 % |

The computer was busy with other builds during this run, so the speeds are a lower limit. Counts, memory and errors do not depend on that.

## What limits the local stack

The end was not reached: at 15,000 clicks a second nothing was waiting after the last click, and everything was counted 0.7 s later. The part that works hardest is the **collector**. At 10,000 clicks a second it used one full processor core, for checking a signature
and reading and writing JSON for each click. The two workers together used a fifth of a core and PostgreSQL less than a tenth, because thousands of clicks become a few hundred row changes. So the first step here would be a second collector, and nothing has to be agreed between the two.

In production the order is different. There the number of different ads is a hundred times larger, and PostgreSQL gets the work that the small number of ads spares it here.

## Ten times and a hundred times more

| | Today | × 10 | × 100 |
|---|---|---|---|
| Clicks a second, peak | 57,870 | 578,700 | 5,787,000 |
| Into Kafka, before copies | 4.2 MB a second | 42 MB a second | 417 MB a second |
| First thing that breaks | rows a second in PostgreSQL | the same, clearly | network and storage of the log |
| Change | checkpoint every 10 s, minutes partitioned by day | several primaries, chosen by advertiser: a partition of the log then belongs to one database, so position and counts stay in one transaction. Or a column store with absolute values for each window (ADR 0002) | count in every region, near the collectors; only sums travel. Raw logs stay in their region |
| Workers | 8 | 80 threads or more, 512 partitions | thousands of partitions in several clusters |
| Ids in memory | 1.0 GB | ten times that: still possible, but a restart reads 520 million records again. Now saved state pays off, as in Flink | the same, for each region |
| Replay | one process for two hours | spread by ad over many processes | a batch engine over object storage |

Two parts of the design do not change with size: the log is the truth, and position and counts are saved together.
