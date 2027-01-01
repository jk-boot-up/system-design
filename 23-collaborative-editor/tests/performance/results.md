# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25; 1 January 2027. No other builds were running; the desktop was in normal use. Two editor servers of 384 MB, PostgreSQL 18.7 and Redis 8.4.8 share the four processors. The load generator runs outside Docker.

Every writer has the algorithm of the browser, its own text and its own connection, half of them on each server. Times run from the key press until the receipt is there, or until a writer on the other server has the letter.

## Load

`./run.sh load --docs 40 --pens 5 --keys 5 --seconds 30` and so on, one after another on the same servers. 10 seconds of warm-up before each are not counted. Milliseconds:

| Load | Updates stored a second | Receipt p50 | p95 | p99 | At the other server p50 | p95 | p99 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 40 texts with 5 writers, 2 keys a second each | 400 | 1.7 | 6.2 | 13.3 | 2.3 | 8.4 | 17.1 |
| the same, 4 keys a second | 799 | 2.1 | 25.8 | 148.0 | 2.8 | 34.8 | 190.8 |
| the same, 5 keys a second | 992 | 4.8 | 196.4 | 427.9 | 6.6 | 265.9 | 500.3 |
| one text with 50 writers, 5 keys a second | 250 | 2.9 | 12.3 | 23.7 | 3.8 | 14.0 | 24.9 |
| one text with 100 writers, 5 keys a second | 423 | 64.0 | 222.0 | 316.0 | 68.3 | 214.1 | 323.7 |
| 160 texts with 5 people, a key every 3 seconds | 237 | 1.9 | 7.6 | 17.5 | 2.5 | 10.3 | 23.3 |

In every run all writers and the database had the same text at the end. The longest pause of the load generator was 22 ms, except with 100 writers in one text: there it was 373 ms, so those times are partly its own.

The very first run, on servers that had just started, at 992 updates a second: receipt 35.0 / 223.1 / 408.3 ms, other server 55.6 / 299.5 / 461.6 ms.

Runs vary. At 800 updates a second another run had 1.9 / 10.9 / 24.6 ms until the receipt. At 1,000 the 95 % value was between 190 and 300 ms in all runs.

## Updates in one transaction

From `editor_commit_batch`, both servers together:

| Writers in one text | Updates | Transactions | Average |
|---:|---:|---:|---:|
| 50 | 7,424 | 6,826 | 1.1 |
| 100 | 13,276 | 4,165 | 3.2 |

## A larger pool of database connections

20 instead of 10 for each server, 990 updates a second: receipt 12.1 / 191.7 / 491.9 ms. No gain.

## Memory

| | editor-1 | editor-2 | PostgreSQL | Redis |
|---|---:|---:|---:|---:|
| 200 connections, 1,000 updates a second | 293 MB | 271 MB | 111 MB | 5 MB |
| 800 connections, 240 updates a second | 341 MB | 330 MB | 118 MB | 7 MB |

What a connection costs, counted by Java itself with 600 of them on one server: 70 MB more living objects in the heap, which is 117 KB each, and 21.5 MB more outside it, which is 36 KB each.

## Too many connections

1,500 clients for two servers that take 500 each: both stayed at 500, refused the rest with 503, and went on working. Before the limit existed, 2,000 clients ended both servers, one after the other, with `OutOfMemoryError`.

## Before and after

The same load, 1,000 key presses a second, heap of 172 MB:

| Version | p50 | p95 | p99 | Memory of a server |
|---|---:|---:|---:|---|
| first version | 205.7 | 849.2 | 1,364.2 | 397 MB, at its limit |
| without compression | 109.7 | 607.8 | 970.2 | measured with a higher limit |
| and with small buffers | 30.0 | 294.1 | 621.9 | 244 MB |

The last two lines are from freshly started servers, like the first.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md).
