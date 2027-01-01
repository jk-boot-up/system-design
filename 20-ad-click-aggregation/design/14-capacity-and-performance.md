# 14 Capacity and performance

## From people to machines

The starting point is one billion clicks a day. Everything below is arithmetic from that number, except where a measurement is named.

| Quantity | Calculation | Result |
|---|---|---|
| Clicks a second, average | 1,000,000,000 ÷ 86,400 | 11,574 |
| Clicks a second, peak | 11,574 × 5 | 57,870 |
| Size of a record in Kafka | measured in the load test, compressed | {{REC}} bytes |
| Into Kafka at the peak | 57,870 × {{REC}} | {{MBIN}} |
| Kafka storage | 1,000,000,000 × {{REC}} bytes × 7 days × 3 copies | {{TB}} |
| Result rows a day | 100,000 ads active in a minute × 1,440 | 144 million |
| Result storage a day | 144 million × 100 bytes | 14.4 GB |
| Ids in memory at the peak | 57,870 × 60 × 15 minutes | 52 million |
| Memory for them | 52 million × 19.4 bytes | 1.0 GB |

**How many partitions?** One worker thread does everything for its partitions. In memory one thread judges about 500,000 to 600,000 clicks a second; reading from Kafka and parsing JSON (JavaScript Object Notation) costs more than that. The whole local stack, where Kafka, PostgreSQL, the collector and two workers
share 4 processor cores, carried {{STACKRATE}} clicks a second. If one partition should carry at most 2,000 clicks a second, the peak needs 57,870 ÷ 2,000 = 29. The manifests say 64, because the number can never be changed in place, and with 64 one worker of 8 owns 8.

**How many brokers?** The bandwidth is no reason for more than three. Three are needed for three copies.

**How large must a worker be?** 1.0 GB ÷ 8 workers for the ids, twice that when half of the workers are lost, and the Java heap around it: the manifests give 2 GB.

**PostgreSQL.** Each worker writes the difference once a second. With 64 partitions and 100,000 active ads a minute, at most 100,000 rows change in a second in the worst case, if every ad gets a click every second; with a billion clicks a day an average ad of the 100,000 gets one click in 9 seconds, so at most 11,574 rows change in a second, and at the peak 57,870.
That is more than one ordinary primary likes. The answer is a longer interval: with 10 seconds between checkpoints, clicks on the same ad and minute fall together, the skew helps, and freshness goes from 1 to 10 seconds. **This is the first real bottleneck.**

## Measured on this computer

The full tables, the command and the machine are in [results](../tests/performance/results.md). In short:

{{SUMMARY}}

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

{{LIMIT}}

## Ten times and a hundred times more

| | Today | × 10 | × 100 |
|---|---|---|---|
| Clicks a second, peak | 57,870 | 578,700 | 5,787,000 |
| Into Kafka, before copies | {{MBIN}} | {{MBIN10}} | {{MBIN100}} |
| First thing that breaks | rows a second in PostgreSQL | the same, clearly | network and storage of the log |
| Change | checkpoint every 10 s, minutes partitioned by day | several primaries, chosen by advertiser: a partition of the log then belongs to one database, so position and counts stay in one transaction. Or a column store with absolute values for each window (ADR 0002) | count in every region, near the collectors; only sums travel. Raw logs stay in their region |
| Workers | 8 | 80 threads or more, 512 partitions | thousands of partitions in several clusters |
| Ids in memory | 1.0 GB | ten times that: still possible, but a restart reads 520 million records again. Now saved state pays off, as in Flink | the same, for each region |
| Replay | one process for two hours | spread by ad over many processes | a batch engine over object storage |

Two parts of the design do not change with size: the log is the truth, and position and counts are saved together.
