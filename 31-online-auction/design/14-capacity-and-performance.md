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

An accepted bid with its two indexes takes 296 bytes, measured after the load test; we count with 300. 10,000,000 × 300 bytes = **3 GB a day**, which is 1.1 TB a year. If bids older than 90 days move to cheap storage, 90 × 3 = 270 GB stay in the database.

An auction row with its index entries is about 400 bytes. 200,000 open auctions are 80 MB. All of that fits into memory, so a bid reads nothing from the disk; it only writes the log.

### Endings

200,000 open auctions with an average length of 7 days: 200,000 ÷ 7 = 28,600 endings a day, one in three seconds. But people like 20:00. If one in twenty ends in the same minute, that is 1,430 in 60 s, or 24 a second. The job ends up to 50 in one transaction, so one transaction in two seconds is enough.

### Viewers and bandwidth

| Case | Arithmetic | Result |
|---|---|---|
| Usual auctions | 100,000 viewers × 1 event in 5 s × 300 bytes | 6 MB/s |
| One hot auction | 20,000 viewers × 10 events a second × 300 bytes | 60 MB/s = 480 Mbit/s |
| Nodes for viewers | 100,000 ÷ 5,000 per node | 20 nodes |

Merging to ten events a second matters. Without it, an auction with @@batch@@ bids a second could send that many events to each of its viewers.

### Nodes

Bids alone need two or three nodes, one for each zone. Viewers decide the number: 20 nodes with 1 GB each. 5,000 streams per node is a limit that we set, not one that we measured; the local test used 500 per node.

## Measured

### One hot auction, 200 bidders in a closed loop on both nodes

| | Accepted a second | p50 | p95 | p99 | Bids per transaction |
|---|---|---|---|---|---|
| One bid per transaction | @@one@@ | @@one50@@ ms | @@one95@@ ms | @@one99@@ ms | 1 |
| Batches of up to 64 | **@@batch@@** | @@batch50@@ ms | @@batch95@@ ms | @@batch99@@ ms | @@avg@@ |

Only the setting `AUCTION_MAX_BATCH` differs. @@hotnote@@

### 500 auctions, the same 200 bidders

@@sp@@ accepted bids a second, p50 @@sp50@@ ms, p95 @@sp95@@ ms, p99 @@sp99@@ ms, and @@spavg@@ bids per transaction. @@spnote@@

### 1,000 viewers of one auction

@@varr@@ events arrived. From sending the bid to reading the event: p50 @@v50@@ ms, p95 @@v95@@ ms, p99 @@v99@@ ms. That contains the whole way: the bid, the commit, Redis for half of the viewers, and 1,000 writes.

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
