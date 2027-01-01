# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25; 1 January 2027. The Mac was in low power mode and short of memory, so a quiet computer will be faster. Kafka, PostgreSQL, one collector, two workers, the report service and the load program share
the four processors.

## Load

`./run.sh load 5000 60` and so on, one after another on the same stack. Groups of 100 clicks are sent at fixed times, whether or not earlier ones were answered. Three of ten clicks go to one ad, one of a hundred is sent twice.

| Clicks a second | Clicks sent | Group of 100: p50 | p95 | p99 | One click until the report shows it: p50 | p95 | Counted |
|---:|---:|---:|---:|---:|---:|---:|---|
| 3,000, right after the start | 60,000 | 22 ms | 629 ms | 978 ms | 949 ms | 1,827 ms | exactly |
| 5,000 | 300,000 | 13 ms | 36 ms | 94 ms | 954 ms | 1,045 ms | exactly |
| 10,000 | 300,000 | 13 ms | 35 ms | 430 ms | 799 ms | 1,039 ms | exactly |
| 15,000 | 450,000 | 13 ms | 98 ms | 713 ms | 961 ms | 1,016 ms | exactly |

| Clicks a second | Sent | Of them copies | Should be billed | Billed |
|---:|---:|---:|---:|---:|
| 3,000 | 60,000 | 612 | 59,388 | 59,388 |
| 5,000 | 300,000 | 3,009 | 296,991 | 296,991 |
| 10,000 | 300,000 | 2,971 | 297,029 | 297,029 |
| 15,000 | 450,000 | 4,404 | 445,596 | 445,596 |

No group had to be sent again, and no click had to wait on the disk of the collector. After all runs the raw log held 1,110,120 records, and the books held 1,110,120 verdicts.

## Sizes and times

| Measured after all runs | Result |
|---|---|
| Raw log in Kafka, compressed | 80.4 MB for 1,110,120 records, 72 bytes each |
| Rows in PostgreSQL | 1,892 billed and 1,253 not billed: one row for 353 clicks |
| A checkpoint | 1,152 of them, 4.9 ms on average |

## Work and memory

In the middle of the run with 10,000 clicks a second. 100 % is one processor core:

| | Processor | Highest memory in all runs | Limit |
|---|---:|---:|---:|
| collector | 100 % | 272 MiB | 288 MiB, now 320 |
| aggregator-1 | 8 % | 236 MiB | 288 MiB |
| aggregator-2 | 12 % | 246 MiB | 288 MiB |
| report | 6 % | 180 MiB | 256 MiB |
| Kafka | 21 % | 600 MiB, with the files that Linux keeps in memory | 600 MiB |
| PostgreSQL | 7 % | 124 MiB | 192 MiB |

No container was killed or restarted.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md).
