# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25; 1 January 2027. **The Mac was in low power mode and had moved 9 GB of other programs' memory to the disk**, so a quiet computer will be faster. Seven storage nodes,
two gateways, PostgreSQL and the load program share four processors and one disk.

Every client sends its next request when the last one is answered.

## Load

`./run.sh load`, three times on the same stack. 40 seconds of small and 10 seconds of large requests before each run are not counted.

Third run:

| Phase | Clients | Requests a second | MB/s | p50 ms | p95 ms | p99 ms | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| write 16 KiB, three copies | 16 | 239 | 3.9 | 55.2 | 138.4 | 240.6 | 0 |
| read 16 KiB | 16 | 1,727 | 28.3 | 7.6 | 20.0 | 32.6 | 0 |
| list 100 names | 8 | 2,166 | | 3.0 | 8.4 | 14.0 | 0 |
| write 8 MiB, 4+2 | 4 | 7 | 54.6 | 581.3 | 1,280.6 | 1,490.1 | 0 |
| read 8 MiB | 4 | 21 | 174.2 | 155.9 | 485.9 | 651.9 | 0 |
| read 8 MiB, one node stopped | 4 | 8 | 71.2 | 330.2 | 1,020.6 | 1,380.0 | 0 |

Second run:

| Phase | Requests a second | MB/s | p50 ms | p95 ms | p99 ms | Errors |
|---|---:|---:|---:|---:|---:|---:|
| write 16 KiB, three copies | 160 | 2.6 | 79.0 | 223.7 | 402.1 | 0 |
| read 16 KiB | 649 | 10.6 | 18.0 | 64.9 | 127.6 | 0 |
| list 100 names | 1,537 | | 3.9 | 12.6 | 24.2 | 0 |
| write 8 MiB, 4+2 | 5 | 42.6 | 624.8 | 1,729.1 | 2,726.7 | 0 |
| read 8 MiB | 16 | 135.4 | 178.6 | 635.7 | 1,291.5 | 0 |
| read 8 MiB, one node stopped | 28 | 237.7 | 109.0 | 384.8 | 452.1 | 0 |

First run, right after the start:

| Phase | Requests a second | MB/s | p50 ms | p95 ms | p99 ms | Errors |
|---|---:|---:|---:|---:|---:|---:|
| write 16 KiB, three copies | 152 | 2.5 | 85.3 | 237.1 | 364.7 | 0 |
| read 16 KiB | 661 | 10.8 | 20.2 | 54.5 | 78.1 | 0 |
| list 100 names | 857 | | 5.6 | 28.0 | 56.2 | 0 |
| write 8 MiB, 4+2 | 5 | 42.9 | 616.7 | 1,553.2 | 3,153.8 | 0 |
| read 8 MiB | 9 | 76.3 | 389.3 | 939.2 | 1,074.6 | 0 |
| read 8 MiB, one node stopped | 4 | 34.4 | 853.9 | 2,054.1 | 2,426.9 | 0 |

With a node stopped the speed depends on whether its shards are being rebuilt at that moment. The stack gives a node up after 20 seconds.

The load program runs inside Docker. Run from the Mac, four large uploads at once took 2.2 seconds instead of 1.3, because of the way from the Mac into Docker.

## The code alone

`./run.sh bench`, one core, megabytes of data a second:

| Code | Encode | Rebuild one shard | Rebuild two |
|---|---:|---:|---:|
| 1+2 | 1,053 | 7,011 | 12,304 |
| 4+2 | 740 | 761 | 764 |
| 6+3 | 506 | 510 | 514 |
| 10+4 | 382 | 393 | 394 |

With 1+2 the shards are plain copies, so rebuilding is copying.

## Memory

Highest use in the three runs, in millions of bytes:

| | Highest | Limit |
|---|---:|---:|
| gateway-1 | 365 | 436 |
| gateway-2 | 352 | 436 |
| a storage node | 153 | 151 |
| PostgreSQL | 192 | 201 |

A storage node always touches its limit, because Linux uses what is free to keep parts of its files. The processes themselves hold 127 to 130. No container was killed.

Java's own count of a gateway after the load: heap 144 (in that test), loaded classes 73, compiled code 40, the C library 35 and for moments 74 while the compiler works.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md).
