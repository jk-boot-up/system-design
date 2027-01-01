# Online auction

An auction house that runs on your computer: bids in strict order from two nodes, maximum bids that work for you while you sleep, an end that moves when somebody bids in the last seconds, exactly one ending, exactly one payment, and live prices.

**[Watch the animated walkthrough](design/walkthrough/index.html)** · [Design documents](design/README.md) · [Interview guide](design/16-interview-guide.md) · [Status](STATUS.md)

## The idea in one minute

The state that decides the next bid is **one row** in PostgreSQL. Whoever holds its lock may change the auction. That gives one order for all bids, on however many nodes, and one ending.

A lock per bid is slow on a popular item, because each bid waits for the disk. So each node collects the waiting bids of an auction and decides up to 64 of them in **one transaction**. The lock makes the result right; the batch makes it fast.

| One hot auction, 200 bidders, this computer | One bid per transaction | Batches |
|---|---|---|
| Bids decided a second | @@one@@ | **@@batch@@** |
| 95 of 100 answered within | @@one95@@ ms | **@@batch95@@ ms** |

## Run it

```bash
./run.sh up      # builds and starts everything; the first time takes some minutes
./run.sh demo    # tells the story in the terminal, about two minutes
./run.sh test    # unit and container tests of both services
./run.sh load    # load test, about two minutes
./run.sh down    # stops everything and deletes its data
```

After `up`, open <http://localhost:22181> and <http://localhost:22182> side by side. They are two nodes of the same service. Start an auction in one, bid under two names, and watch the price move in both. See [PREREQUISITES](PREREQUISITES.md) for what you need.

### Things to try

- **Bid in the last seconds.** The end moves to 30 seconds from now.
- **Stop Redis**: `docker compose -f deploy/compose/compose.yaml stop redis`. Bids go on; the other window is up to two seconds behind.
- **Stop a node in the middle of an auction.** The other one goes on alone, and also ends it.
- **Stop the settlement service** before an auction ends, and start it again later. The payment arrives.
- **Win as `declined-dora`.** The card is refused three times, and the settlement becomes `UNPAID`.
- **Switch the batches off**: `AUCTION_MAX_BATCH=1 docker compose -f deploy/compose/compose.yaml up -d`, then `java tests/performance/LoadTest.java hot 200 20`.

## Where to look in the code

| File | Why it is interesting |
|---|---|
| [`BidRules`](services/auction-service/src/main/java/com/jkbootup/auction/core/BidRules.java) | All rules of the auction, as a pure function |
| [`Mailboxes`](services/auction-service/src/main/java/com/jkbootup/auction/core/Mailboxes.java) | One worker per auction, batches that form by themselves |
| [`PriceGuard`](services/auction-service/src/main/java/com/jkbootup/auction/core/PriceGuard.java) | Why an old copy is good enough to say no |
| [`BiddingService`](services/auction-service/src/main/java/com/jkbootup/auction/service/BiddingService.java) | The transaction of a batch |
| [`Endings`](services/auction-service/src/main/java/com/jkbootup/auction/service/Endings.java) | Exactly one ending |
| [`LiveHub`](services/auction-service/src/main/java/com/jkbootup/auction/live/LiveHub.java) | Many viewers without a queue for each |
| [`SettlementWorker`](services/settlement-service/src/main/java/com/jkbootup/auction/settlement/SettlementWorker.java) | One charge, whatever crashes |

## What runs on this computer and what does not

Everything that this folder describes as built runs here, in containers that may use at most 1,472 MB together.

| Not here | Why not | What stands in for it |
|---|---|---|
| 100,000 viewers | At 5,000 per node that is 20 nodes of 1 GB, so 20 GB of memory. One computer also has only about 64,000 ports to connect from to one address | 1,000 viewers on two nodes, and the arithmetic in [14](design/14-capacity-and-performance.md) |
| A database split by auction over several machines | Four databases with standbys are eight machines. On one disk they would only take turns | One PostgreSQL; the tables already carry the auction's number everywhere |
| A synchronous standby in another zone | There is one machine, so its loss cannot be survived | A normal commit to the local disk |
| Kubernetes with zones and an autoscaler | The control plane alone needs 1 to 2 GB of the 4 GB that containers have | The files in `deploy/k8s`; they render, but were not applied |
| Real payments and cards | Needs a contract with a provider, and card data has no place in a study project | A table that behaves like a provider with keys |
