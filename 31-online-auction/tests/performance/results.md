# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25; 2 January 2027. The Mac was in low power mode and short of memory, so a quiet computer will be faster. Two auction nodes, PostgreSQL, Redis, the settlement service and the load program share the four processors.

`./run.sh load` does all four runs. Bidders are a closed loop: each sends the next bid when the last one is answered. 20 seconds of warm-up come first and are not counted.

## Bids, 200 bidders on both nodes

| | Accepted a second | Refused a second | p50 | p95 | p99 | Errors |
|---|---:|---:|---:|---:|---:|---:|
| One auction, batches of up to 64, 20 s | 66 | 2,153 | 70 ms | 241 ms | 369 ms | 0 |
| One auction, one transaction for each bid, 20 s | 24 | 602 | 271 ms | 654 ms | 807 ms | 0 |
| 500 auctions, 15 s | 780 | 104 | 176 ms | 573 ms | 877 ms | 0 |

The times are those of the larger group, refused bids on one auction and accepted ones on 500. The other group differs by less than a tenth, except p95 on one auction (209 ms for accepted bids).

| | Transactions a second | Bids in each | Refused early, without the lock | Wait for a connection and the row | Read and decide | Write | Commit |
|---|---:|---:|---:|---:|---:|---:|---:|
| One auction, batches | 58 | 24.5 | 737 a second | 12.7 ms | 4.5 ms | 3.1 ms | 3.2 ms |
| One auction, one by one | 620 | 1 | 1 a second | 1.6 ms | 0.6 ms | 0.1 ms | 0.7 ms |
| 500 auctions | 846 | 1.0 | 4 a second | 157.1 ms | 5.8 ms | 7.8 ms | 7.7 ms |

After each run on one auction the number of its last bid was equal to its count of bids: 2,265 and 877. No number was missing and none was given twice.

## Viewers

1,000 viewers of one auction, 500 on each node, and five bids a second for ten seconds. All 1,000 connected and all saw the last bid. 50,000 of 50,000 events arrived: p50 37 ms, p95 394 ms, p99 691 ms from sending the bid to reading the event.

## Sizes and memory

30,955 bids with their indexes took 295 bytes each.

| | Highest memory | Limit |
|---|---:|---:|
| each auction node | 243 MiB | 384 MiB |
| settlement | 145 MiB | 288 MiB |
| PostgreSQL | 253 MiB | 384 MiB |
| Redis | 6 MiB | 64 MiB |

The auction nodes were started anew before the last run, so their number covers only that one. Nothing was killed.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md).
