# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25; 2 January 2027. The Mac was in low power mode and short of memory, so a quiet computer will be faster, above all at the slow end.

The cluster is one controller and three brokers with 320 MB each. The topic has 6 partitions with three copies, and two copies must be in sync. The load program runs in a fourth container of the same Docker machine: it takes processor time from the brokers. Messages have 200 bytes. Each row comes
from one run with 10 seconds of warm-up and 10 seconds of measurement.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md).

## A fixed rate: how long does a message take?

`./run.sh load`, 20,000 messages a second. The time runs from the moment when a message should have been sent, so a broker that stops for a moment makes all waiting messages late.

| Guarantee | | p50 | p95 | p99 | p99.9 |
|---|---|---:|---:|---:|---:|
| `acks=all` | confirmed | 2.23 ms | 5.64 ms | 25.17 ms | 102.76 ms |
| | at the consumer | 2.29 ms | 5.64 ms | 26.74 ms | 104.86 ms |
| `acks=1` | confirmed | 1.70 ms | 3.21 ms | 6.16 ms | 14.94 ms |
| | at the consumer | 2.29 ms | 4.72 ms | 10.49 ms | 18.35 ms |

About 2 ms of each time is the producer itself, which waits that long for more messages. All 199,999 messages arrived in both runs, none failed.

## Full speed: how much goes through?

One producer process, no consumer.

| Guarantee | Messages a second | MB a second | Messages in a batch |
|---|---:|---:|---:|
| `acks=all` | 207,414 | 41.5 | 316 |
| `acks=1` | 238,929 | 47.8 | 304 |
| `acks=0` | 483,114 | 96.6 | 267 |

The same setting as in the first row gave 340,768 a few minutes later, in the series below. Differences of that size between two runs are normal on this computer; compare factors and not percents. The times of such a run say nothing about the brokers: they show the full buffer of the producer.

## Batches

`./run.sh load batches`, `acks=all`, full speed.

| Largest batch | Messages a second | MB a second | Messages in a batch |
|---|---:|---:|---:|
| every message alone | 1,201 | 0.2 | 1 |
| 4 KB | 41,124 | 8.2 | 18 |
| 16 KB | 150,876 | 30.2 | 76 |
| 64 KB, the default | 340,768 | 68.2 | 319 |
| 256 KB | 496,574 | 99.3 | 1,211 |
| 64 KB, compressed | 498,507 | 99.7 (before compression) | 330 |

## Copies or a flush to disk

`QUEUE_FLUSH=always`: every append is forced to the disk before it counts, on the leader and on both followers.

| | 20,000 a second: p50 | p95 | p99 | Full speed, messages a second |
|---|---:|---:|---:|---:|
| three copies, no flush for each batch | 2.23 ms | 5.64 ms | 25.17 ms | 207,414 and 340,768 |
| three copies and a flush on each | 3.47 ms | 12.85 ms | 25.17 ms | 118,847 |

The disk belongs to the virtual machine of Docker. Whether a flush there really reaches the disk of the Mac is not known, so a real server can lose more time.

## When something breaks

`queue trial` sends 2,000 messages a second with `acks=all`, notes what was confirmed, and then reads everything again.

| What happened | Confirmed | Lost | Doubled | Out of order | Longest time without a confirmation |
|---|---:|---:|---:|---:|---:|
| Leader killed (smoke test) | 24,002 | 0 | 0 | 0 | 4.7 s |
| Leader killed (demo) | 28,002 | 0 | 0 | 0 | 4.3 s |
| Leader frozen (smoke test) | 28,002 | 0 | 0 | 0 | 8.3 s |
| Leader frozen for about 6 s (demo) | 36,002 | 0 | 0 | 0 | 9.1 s |
| Controller stopped | 8,002 | 0 | 0 | 0 | 0.3 s |
| Leader frozen, but with `acks=1` | 27,994 | **12,178** | 0 | 0 | 5.9 s |

## Memory

| Container | Highest use, files included | Its own memory | Limit |
|---|---:|---:|---:|
| controller | 60 MiB | 53 MiB | 160 MiB |
| each broker | 323 MiB | about 210 MiB | 320 MiB |
| tools | 289 MiB | | 512 MiB |

The brokers fill their limit with files that the kernel keeps in memory and gives back when needed. No container was restarted and none ran out of memory.
