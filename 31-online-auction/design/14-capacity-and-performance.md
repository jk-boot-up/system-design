# 14 Capacity and performance

Numbers under "estimate" are arithmetic. Numbers under "measured" come from this computer; [results.md](../tests/performance/results.md) has the commands and the circumstances.

## Estimate

### Bids

| Step | Result |
|---|---|
| 2,000,000 people a day × 5 bids | 10,000,000 bids a day |
| ÷ 86,400 s | about 116 a second on average |
| × 8.6 in the evening | **1,000 a second at the peak** |

### Storage

An accepted bid with its two indexes takes 300 bytes, measured after the load test. 10,000,000 × 300 bytes = **3 GB a day**, which is 1.1 TB a year. If bids older than 90 days move to cheap storage, 90 × 3 = 270 GB stay in the database.

An auction row with its index entries is about 400 bytes. 200,000 open auctions are 80 MB. All of that fits into memory, so a bid reads nothing from the disk; it only writes the log.

### Endings

200,000 open auctions with an average length of 7 days: 200,000 ÷ 7 = 28,600 endings a day, one in three seconds. But people like 20:00. If one in twenty ends in the same minute, that is 1,430 in 60 s, or 24 a second. The job ends up to 50 in one transaction, so one transaction in two seconds is enough.

### Viewers and bandwidth

| Case | Arithmetic | Result |
|---|---|---|
| Usual auctions | 100,000 viewers × 1 event in 5 s × 300 bytes | 6 MB/s |
| One hot auction | 20,000 viewers × 10 events a second × 300 bytes | 60 MB/s = 480 Mbit/s |
| Nodes for viewers | 100,000 ÷ 5,000 per node | 20 nodes |

Merging to ten events a second matters. Without it, an auction with hundreds of accepted bids a second could send that many events to each of its viewers.

### Nodes

Bids alone need two or three nodes, one for each zone. Viewers decide the number: 20 nodes with 1 GB each. 5,000 streams per node is a limit that we set, not one that we measured; the local test used 500 per node.

## Measured

### One hot auction, 200 bidders in a closed loop on both nodes

| | Answered a second | Of them accepted | p50 | p95 | p99 | Bids per transaction | Transactions a second |
|---|---|---|---|---|---|---|---|
| One bid per transaction | 626 | 24 | 271 ms | 654 ms | 807 ms | 1 | 620 |
| Batches of up to 64 | **2,219** | 66 | 70 ms | 241 ms | 369 ms | 24.5 | 58 |

Only the setting `AUCTION_MAX_BATCH` differs. Three and a half times as many bids are answered with a tenth of the transactions.

Most bids are refused, and that is the nature of a hot auction: 200 people see the same price and bid at once, and after the first few have raised it the others are too low. So the number that shows the strength of the design is the bids *answered*, not the ones accepted. With batches, a third of them (737 a second) were refused early from
the price in memory and never reached the lock.

### 500 auctions, the same 200 bidders

780 accepted bids a second and 104 refused ones; p50 176 ms, p95 573 ms, p99 877 ms, and 1.0 bids per transaction. Here nearly every bid is a transaction of its own, because two bids rarely meet at the same auction.

Of these 176 ms, 157 are spent waiting for one of the 12 database connections of a node, and only 21 in the database. More connections would not help: the two nodes, PostgreSQL and the load program used all four processors. At the assumed peak of 1,000 bids a second, this laptop is a little too small.

### 1,000 viewers of one auction

All 50,000 events arrived: 50 bids, each seen by all 1,000 viewers. From sending the bid to reading the event: p50 37 ms, p95 394 ms, p99 691 ms. That contains the whole way: the bid, the commit, Redis for half of the viewers, and 1,000 writes.

## What limits it

**One hot auction:** the time of one transaction on the row. With a lock per bid, throughput is 1 ÷ (time of a transaction). With batches it is (bids in a batch) ÷ (time of a transaction), and that time grows only slowly with the batch: one more row to insert, but not one more flush to the disk.

**Many auctions:** the processor of the computer, shared by two nodes, the database and the load test itself. In production they would not share it.

**Viewers:** writing each event to each connection. The bytes are ready; the system calls remain.

The rules are not a limit. One decision is a few comparisons on data in memory.

## Ten times more

10,000 bids a second, 1,000,000 viewers.

1. Split the auctions over four databases by number. Each takes 2,500 bids a second. Nothing in the code crosses auctions, so this is a choice of the connection by `auction_id`.
2. Make the live view a service of its own. 200 nodes at 5,000 viewers, or fewer if a measurement allows more per node.
3. Send each auction's bids to one node, by a hash of the number. Batches get larger. A wrong route is slower, not wrong.

## A hundred times more

100,000 bids a second, 10,000,000 viewers, and single auctions with ten thousand bids a second.

1. The hottest auctions move to an owner in memory with a replicated log. The others stay as they are; `BidRules` is the same.
2. Viewers get the price from a content delivery network, as a small file that lives for one second. Open connections are only for those who bid.
3. Spread the ends. A hundred times more auctions at 20:00 are 2,400 endings a second, for no reason but habit.
