# 16 Interview guide

## Questions to ask at the start

| Question | Why it matters | What we assume here |
|---|---|---|
| Open bids or sealed bids? | Sealed bids need no live prices and no fast ordering | Open price, secret maximum |
| Does the system bid for people up to a maximum? | Changes the rules, the number of requests and what is secret | Yes |
| Fixed end, or can it move? | Decides how closing works | A late bid leaves 30 s |
| How many auctions, bids and viewers at the peak? | Three independent limits | 200,000 open, 1,000 bids a second, 100,000 viewers |
| How hot is the hottest auction? | The one part that cannot be split | Hundreds of bids a second |
| What must a bidder know after a click? | A definite answer needs a commit first | "Counted" is a promise |
| Is payment part of it? | A border to another system, and money must move once | Hand-over and one charge |

## A plan for 45 minutes

| Minutes | Do |
|---|---|
| 0–5 | Questions. Write down the three hard things: order, end, hot item |
| 5–9 | The estimate, out loud |
| 9–12 | API: create, bid with a key, live stream |
| 12–20 | The picture: service, database, live channel, outbox, payment. Follow one bid through it |
| 20–32 | Deep dive: order under contention. Row lock, then batches, then owner in memory as the next step |
| 32–38 | The end: extension, exactly once, the payment |
| 38–43 | Failures and growth |
| 43–45 | What you would build first, and what you would measure |

Draw the simple version first: one table, one lock. Say that it is correct, say where it stops, and improve it from there. That shows more than starting with a log and a cluster.

## The estimate

- 2 million people a day × 5 bids = 10 million bids a day. Divided by 86,400 s, that is about 116 a second on average. Evenings are 8 to 9 times busier: **1,000 a second**.
- 10 million × 300 bytes = **3 GB a day**, or about 1.1 TB a year. One database can hold it, but old bids should move away.
- 200,000 open auctions of 7 days on average: about 29,000 endings a day. If one in twenty ends in the same popular minute, that is about 1,400 in a minute, or **24 a second**.
- 100,000 viewers with one event of 300 bytes every 5 s: 6 MB/s. One hot auction with 20,000 viewers and 10 events a second: **60 MB/s**. The hot item costs more than all the others together.
- The surprise: 1,000 bids a second are easy for a database. 500 on **one row** are not.

## The central trade-off

*How do you give the bids on one item an order, and still take hundreds a second?*

| | Row lock per bid | Row lock per batch | Owner in memory |
|---|---|---|---|
| Correct because of | The database | The database | Ownership with leases and fencing |
| Hot auction | @@one@@/s measured | @@batch@@/s measured | Tens of thousands |
| When a node dies | Nothing to do | Nothing to do | Find a new owner, replay |
| To build | Nothing | One class | A small distributed system |

The answer here is the middle column. It has the correctness of the simple version and removes the reason why it is slow: the wait for the disk is shared.

## Deep dives

**Why not optimistic locking with a version number?**
It is good when conflicts are rare. On a hot auction, conflicts are normal: 200 people read version 7, one wins, 199 did their work for nothing and try again. A lock makes them wait in a queue instead of colliding.

**A bid arrives 5 ms before the end but gets the lock 10 ms later. Does it count?**
No. It counts when it is put in order. If arrival counted, two nodes with different clocks would decide it, and an auction could get a bid after its end was announced. With the extension it is also rarely important: a bid in the last seconds makes the end move.

**Where exactly do you read the clock?**
After the lock, as a statement of its own. In PostgreSQL, `now()` is the start of the transaction, and `clock_timestamp()` in the locking `SELECT` is computed before the wait. Both would let a late bid in. We have a test that shows the difference.

**How do you close an auction exactly once with twenty nodes?**
The change from open to sold happens under the lock, and only if the row is still open. So twenty nodes may try. `SKIP LOCKED` lets them share the work. The order for the payment is saved in the same transaction. After that everything is at least once, with a key that makes repeats harmless.

**Can the closing job miss an auction for ever?**
With `SKIP LOCKED` alone, nearly: if late bids keep the row locked at each look. That is why a batch that finds the time over ends the auction itself.

**The bidder's phone loses the connection right after the click. What now?**
The page repeats the bid with the same key. If it was saved, the stored answer comes back, from any node. If not, it is decided now. Without a key, the bidder would have to guess.

**How can you refuse a bid from a cache? Isn't the cache old?**
Yes, and it does not matter, because prices only rise. Too low for an old price is too low now. The other direction is forbidden: a cache may never *accept*. One detail: the leader may raise their own maximum by less than a step, so the guard lets the known leader through.

**How do 20,000 people see the price of one item?**
Server-sent events, the complete state in each message, at most ten a second for each viewer. The bytes are made once. A slow phone skips to the newest state. Between the nodes, one message per node through Redis, not one per viewer.

**What if Redis loses a message?**
The next one repairs it, because each is complete. If there is no next one, the re-read after two seconds does.

## Follow-up questions

- *Ten times the bids?* Split by auction over several databases. No transaction touches two auctions.
- *Ten thousand bids a second on one item?* Now an owner in memory with a replicated log is worth its price: one thread decides in microseconds, and the log is written in groups. You need leases with fencing tokens, so that an old owner cannot write.
- *Several regions?* An auction lives in one region, and its bids go there. Two regions cannot decide one order without waiting for each other. Viewers can be served nearby.
- *Everything ends at 20:00?* Offer sellers slightly different minutes. The queue of due auctions is worked off in order anyway.
- *How do you find sellers who bid on their own items?* Offline, from the history: accounts that bid for one seller again and again and never win. Not in the path of a bid.
- *Could the leader's maximum leak?* Only through a type that contains it. The type for events does not.
- *A bidder says: "I was first!"* The history has the number and the time of each bid, and can be replayed.

## Common mistakes

- Reading the price, comparing in the application and then writing, without a lock: two winners.
- Trusting the browser's time, or a timer in the memory of one node.
- Calling the payment inside the transaction that ends the auction.
- Saying "Kafka gives the order" and not saying how the bidder gets an answer.
- Sending the leader's maximum to the browser and hiding it there.
- Adding nodes to make one hot auction faster.
- Sending differences to viewers without a plan for a lost one.
- Forgetting that the end can move while the closing job is looking at it.
