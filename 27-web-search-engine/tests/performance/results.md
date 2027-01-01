# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25; 2 January 2027. The Mac was in low power mode and short of memory, so a quiet computer will be faster, above all at the slow end.

## Load

`./run.sh load 100 20 8`. The load program runs in Docker beside the stack. Searches start at fixed times, whether or not earlier ones were answered, and the time counts from the moment a search was due. 40 seconds of warm-up come first and are not counted. Each row is 20 seconds.

| | Searches a second | p50 | p95 | p99 | Slowest | Refused | Answers with holes |
|---|---:|---:|---:|---:|---:|---:|---:|
| Normal | 100 | 3.6 ms | 53 ms | 106 ms | 150 ms | 0 | 0 |
| 1 leaf call in 20 stalls for 150 ms, no second call | 100 | 3.7 ms | 155 ms | 178 ms | 248 ms | 0 | 0 |
| The same, with a second call | 100 | 3.9 ms | 36 ms | 128 ms | 265 ms | 0 | 0 |
| Twice as many | 200 | 2.5 ms | 104 ms | 466 ms | 675 ms | 0 | 0 |
| Four times as many | 400 | 2.1 ms | 127 ms | 221 ms | 396 ms | 0 | 0 |
| Eight times as many | 800 | 53 ms | 566 ms | 1,141 ms | 1,616 ms | 3,758 of 16,000 | 206 |
| With the cache, 59 % from it | 400 | 1.7 ms | 115 ms | 300 ms | 567 ms | 69 of 8,000, all in the first second | 47 |

Second calls: 4.1 % of the leaf calls in the normal run, 7.9 % with stalls, 2.3 % at 800 searches a second, when the budget is used up. That is intended: extra calls would only add to the load.

The refusals at 800 came in waves, from 0 to 540 a second.

| | Processor time in the whole run | Highest memory | Limit |
|---|---:|---:|---:|
| root | 130 s | 400 MiB | 448 MiB |
| each leaf | 66 to 69 s | 251 to 267 MiB | 288 MiB |
| PostgreSQL | 11 s | 160 MiB, with files that Linux keeps in memory | 160 MiB |

Nothing was killed or restarted.

## Freshness

20 pages were sent one after another, and each was searched until it appeared: 111 ms to 1,325 ms, 889 ms at the median. The leaf makes changes searchable once a second.

## Index

`./run.sh bench`. 50,000 pages, 32.1 MB of text, 14,160 different words, 2,298,349 entries in the lists. No containers.

| 50,000 pages, one thread, microseconds | p50 | p95 | p99 | Pages scored |
|---|---:|---:|---:|---:|
| Any of 3 words, every page | 1,680 | 2,076 | 2,190 | 43,301 |
| Any of 3 words, blocks skipped | 296 | 3,018 | 3,563 | 93 |
| Any of 3 words with link value, every page | 1,855 | 2,288 | 2,402 | 43,301 |
| Any of 3 words with link value, blocks skipped | 233 | 1,479 | 1,655 | 39 |
| Any of 3 words, Lucene | 412 | 1,048 | 1,525 | |
| All of 2 words | 810 | 1,698 | 1,705 | 17,633 |
| All of 2 words, Lucene | 386 | 904 | 1,351 | |
| Phrase of 2 words | 3,506 | 10,285 | 11,198 | 11,772 |
| Spelling, a word with two mistakes | 407 | 553 | 553 | |

| | Here | Lucene |
|---|---:|---:|
| Building, with merging to one segment | 2.94 s | 2.41 s |
| Size with the texts | 30.6 MB | 21.6 MB |

PageRank and loading the ranks: 0.81 s. Two shards that count words for themselves find 84.6 % of the same ten pages as with common counts; by the true scores their ten are worth 99.94 % of the best ten.

## Two leaves that swap their addresses

`leaf-0a` and `leaf-1a` were stopped together and started in the other order, three times, with 40 searches after each. The first time they came back with each other's address, and all 40 answers were complete. The other times they kept their addresses; one answer said that it was partial, and two searches got 503 while the leaves were still cold. None gave a wrong number of pages without saying so. Before the leaves checked the shard, such a
search lost half of the pages without saying so.

What the numbers mean is in [document 14](../../design/14-capacity-and-performance.md).
