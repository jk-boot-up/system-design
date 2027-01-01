# 0001 The row lock orders the bids, a mailbox batches them

## Context
All bids of one auction need one order, or two people can both be told that they lead. Bids for the same auction arrive on every node. Most auctions get a
bid every few minutes. A few get hundreds in a second, and those are the ones that people watch.

## Options

| Option | Order comes from | What it costs here |
|---|---|---|
| Lock the row for every bid | The database | Nothing extra to build. One commit per bid, one after the other: @@one@@ bids decided a second on one auction in our test, with p95 at @@one95@@ ms |
| Optimistic version check and retry | The database | The same commits, plus the work of every loser. With 200 rivals on a row almost everybody loses and tries again |
| **Lock the row once per batch** | The database | A mailbox class of about 120 lines. @@batch@@ bids decided a second, p95 @@batch95@@ ms, @@avg@@ bids per transaction |
| One owner per auction in memory (actor) | The owner | Needs ownership with leases and fencing tokens, a hand-over when a node dies, and routing. A mistake there means two owners, so two orders |
| Partitioned log (Kafka), one partition per auction group | The partition | A broker to run (about 1 GB here). The bidder's answer has to travel back from the consumer. A hot auction slows its neighbours in the partition |

## Decision
`SELECT … FOR UPDATE` on the auction row decides the order, on every node. In front of it, each node has a mailbox per auction. One worker takes up to 64
waiting bids, locks once, decides all in memory with `BidRules`, and commits once. A batch is never waited for: it forms while the commit before it runs.

The two parts have different jobs. The lock makes the result **right**. The mailbox makes it **fast**. With a broken mailbox, bids would be slow, never wrong.

## Consequences
- No ownership, no election, no sticky routing. Any node can take any bid, and a dead node leaves nothing behind but a released lock.
- A failed transaction fails its whole batch. All bidders in it are told "outcome unknown, send again with the same key".
- Two nodes that share a hot auction still compete for the lock. Sending an auction's bids to one node makes batches larger, but it is only an improvement of
  speed and may be wrong for a while without harm.
- `AUCTION_MAX_BATCH=1` turns the batches off, so that the difference can be measured at any time.

## When to choose differently
- **Plain row lock**: when no auction gets more than about a hundred bids a second. It is the right first version.
- **Owner in memory**: when one auction must take tens of thousands of bids a second, as at an exchange. Then the leases and the replay are worth it.
- **Log**: when many other systems need every bid as a stream anyway, and an answer after some tens of milliseconds more is acceptable.
