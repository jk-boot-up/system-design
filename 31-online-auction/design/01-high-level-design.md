# 01 High-level design

## The picture

```mermaid
flowchart LR
  B[Bidders] -->|HTTP: bid| A1
  B -->|HTTP: bid| A2
  V[Viewers] -->|server-sent events| A1
  V -->|server-sent events| A2
  subgraph AS[auction-service, every node is the same]
    A1[Node one<br/>mailboxes, live hub, jobs]
    A2[Node two<br/>mailboxes, live hub, jobs]
  end
  A1 -->|lock, decide, commit| P[(PostgreSQL<br/>auction, bid, outbox, notice)]
  A2 -->|lock, decide, commit| P
  A1 <-->|new prices| R[[Redis<br/>publish/subscribe]]
  A2 <-->|new prices| R
  A1 -->|signed order| S[settlement-service]
  S --> SP[(PostgreSQL<br/>settlement)]
  S -->|charge with key| PP[Payment provider<br/>simulated]
```

There are two services. `auction-service` takes bids, serves viewers, ends auctions and hands over the sales. `settlement-service` collects the money. They share no table and no code. PostgreSQL holds
everything that must not be lost. Redis carries news between nodes and holds nothing.

## The five ideas

### One row decides
The state that decides the next bid is one row: price, leader, the leader's maximum, end, status and a number. Whoever holds the lock on this row may change the auction, and nobody else. That gives
one order for bids, extensions, the ending and a cancellation, on however many nodes. The history of bids is written in the same transaction, but never read to decide, so the thousandth bid costs the same as the
first.

### The lock makes it right, the batch makes it fast
A lock per bid means a commit per bid, one after the other. On our computer that is @@one@@ bids a second, accepted or refused. Each node therefore collects waiting bids per auction in a mailbox. One worker locks
the row once, decides up to 64 bids in memory and commits once: @@batch@@ a second on the same computer. The batch is not waited for. It fills while the commit before it is on its way to
the disk. See [decision 0001](adr/0001-row-lock-with-batches.md).

### Prices only rise
This simple fact is used in three places:

- A node may refuse a bid from an **old** copy of the price, without the lock. Too low for an old price is too low for ever. Only hopeless bids are saved from the queue; a good bid is never refused. (`PriceGuard`; a test tries
  60,000 random bids against copies of random age.)
- Refused bids are not stored. A retry gets the same answer because the reason cannot go away.
- News may arrive late, twice or not at all. A higher number always wins.

### A commit first, then the world
Nothing leaves the service before the commit: no answer, no live price, no order. What must follow for certain (payment, notices) is saved in the outbox in the same transaction. What is only nice to have quickly (live
prices) is sent without a guarantee and repaired by a re-read every two seconds.

### Every node is the same
There is no leader, no owner of an auction and no sticky session. Jobs run on every node and stay out of each other's way with `SKIP LOCKED`. A node can be stopped at any time.

## The way of a bid

1. The API checks the token, the key and the amount.
2. `PriceGuard` compares with the last state that this node knows. Hopeless bids end here, after a look whether the key belongs to an earlier accepted bid.
3. The bid goes into the auction's mailbox. If 2,000 are already waiting, the answer is 503.
4. The worker takes a batch and begins a transaction: lock the row, read the clock, look up the keys of the batch.
5. `BidRules` decides one bid after the other. Each works on the result of the one before.
6. Accepted bids, the new row and one notice per person who lost the lead are saved. Commit.
7. The bidders get their answers. The new state goes to the viewers of this node, and through Redis to the others.

## The end

Every node looks for due auctions every 200 ms. An ending changes the status, and saves the order and the notices, in one transaction. A batch of bids that finds the time over does the same. After that the relay delivers the
order to the settlement service until it is accepted, and the settlement service asks the provider until there is a clear answer.

## What was left out on purpose

- **A broker.** There is one reader of sales. An outbox with HTTP is enough ([0008](adr/0008-outbox-over-http-for-the-payment.md)).
- **An owner in memory per auction.** It would be faster still, but needs leases, fencing and a replay ([0001](adr/0001-row-lock-with-batches.md)).
- **A cache for reading auctions.** One read by primary key is cheap, and the live stream answers the question that would otherwise be asked again and again.

## Where the limits are

One hot auction is limited by the commits on one row. All auctions together are limited by one PostgreSQL. Viewers are limited by open connections per node. These three limits are independent, and
[14 Capacity](14-capacity-and-performance.md) says how each is moved.
