# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25; PostgreSQL 18.7; 2 January 2027. The Mac was in low power mode and short of memory, so a quiet computer will be faster, above all at the slow end.

## The service

`./run.sh load`. Two nodes with two processors each, 32 callers in a closed loop: each asks again when it has its answer. The load program runs in Docker beside the nodes. 30 seconds of warm-up come first, then 12 seconds for each row.

| | Calls a second | Identifiers a second | p50 | p95 | p99 | Calls a second in four runs |
|---|---:|---:|---:|---:|---:|---|
| Snowflake, one in a call | 9,207 | 9,207 | 1.87 ms | 10.58 ms | 19.41 ms | 9,207 to 16,866 |
| Snowflake, 100 in a call | 12,999 | 1,299,929 | 1.75 ms | 5.52 ms | 13.09 ms | 12,999 to 16,312 |
| Snowflake, 1,000 in a call | 7,448 | 7,448,140 | 3.11 ms | 10.80 ms | 18.75 ms | 6,866 to 7,670 |
| UUID version 7, 100 in a call | 14,532 | 1,453,218 | 1.71 ms | 4.72 ms | 10.39 ms | 13,039 to 14,640 |
| Number series, 100 in a call | 17,291 | 1,729,070 | 1.44 ms | 4.25 ms | 8.62 ms | 12,928 to 17,291 |

The first numbers of each row are the last of four runs; the last column shows how much they differ.

**Failed calls.** 4 of about 740,000 calls ended with "HTTP/1.1 header parser received no bytes": the connection was closed without an answer. To see who closes it, 32 callers used plain connections instead: 1,837,559 calls in two runs, and the nodes closed none. With Java's HTTP client against the same nodes it happened 3 times in 652,189
calls. So it comes from that client and not from the service; why, we do not know. A caller that gets no answer asks again and gets other identifiers.

| | Processor time in the whole run | Highest memory | Limit |
|---|---:|---:|---:|
| each node | 79 to 80 s | 208 MiB | 320 MiB |
| PostgreSQL | 3.8 s | 96 MiB | 256 MiB |

## The core alone

`./run.sh bench`, with the Java Microbenchmark Harness, five measurements each:

| One thread unless it says more | Time for one |
|---|---:|
| Snowflake, with a clock that never makes it wait | 40 ns |
| Snowflake, with the real clock | 244 ns: the limit of 4,096 in a millisecond |
| Snowflake, four threads on the same node object | 844 ns for each thread, so 4.7 million a second together |
| UUID version 7 | 187 ns |
| UUID version 7, in a batch of 100 | 80 ns |
| UUID version 4 of the JDK | 214 ns |
| Public code | 1,872 ns |

## What the key does to a database

`./run.sh locality`. Two million rows for each kind of key, in transactions of 1,000, into a table with only a primary key and a small text. The cache is 32 MB, so that the larger indexes do not fit into it, as in a large table. `synchronous_commit` and the automatic cleaning are off, to measure the index and not the disk.

| Kind of key | Time | Index | Leaf pages filled | Write-ahead log | Index pages read back | Rows a second in the last tenth | Index and table pages for the 1,000 newest rows |
|---|---:|---:|---:|---:|---:|---:|---:|
| Number series, one node | 14.7 s | 42.9 MB | 90.0 % | 250 MB | 1 | 164,446 | 7 + 11 |
| Number series, eight nodes | 15.2 s | 72.5 MB | 53.3 % | 274 MB | 1 | 112,830 | 28 + 11 |
| Snowflake, eight nodes | 14.2 s | 59.5 MB | 64.9 % | 262 MB | 1 | 127,866 | 11 + 11 |
| Random 64-bit number | 19.4 s | 57.9 MB | 66.7 % | 340 MB | 206,810 | 68,520 | 2,794 + 11 |
| UUID version 7, eight nodes | 16.2 s | 84.2 MB | 64.4 % | 302 MB | 1 | 112,742 | 14 + 13 |
| UUID version 4 | 24.0 s | 76.6 MB | 70.7 % | 409 MB | 448,991 | 61,507 | 2,818 + 13 |

"Pages read back" counts index pages that had left the cache and were needed again. The last column says how many pages PostgreSQL touched to read the 1,000 newest rows.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md).
