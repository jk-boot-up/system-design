# 17. Interview guide: design an online store

How to answer "design an e-commerce platform" in 45 minutes, using this system as the worked example. Every number comes from the
[specification](SPEC.md) or the [capacity model](14-capacity-and-performance.md), and every claim can be checked in the code.

## 17.1 Questions to ask before drawing

| Question | Why the answer changes the design | Assumed here |
|---|---|---|
| Do we sell our own stock, or host other sellers? | A marketplace adds seller accounts, split payments and competing offers for one product | Own stock |
| How uneven is the traffic? | A flash sale puts every buyer on one stock row; average load never shows it | 1.2 orders a second on average, 500 at the peak |
| What must never be wrong? | It decides where transactions are needed and where a delay is acceptable | Stock and money; everything else may lag about a second |
| May we take an order we cannot fill? | If yes, checkout becomes much simpler | No overselling |
| Do we handle card numbers? | It decides how much of the system falls under card-industry rules | No, the payment provider does |

## 17.2 A plan for 45 minutes

| Minutes | Do | Have on the board at the end |
|---|---|---|
| 0–5 | Ask the questions above; agree on scope | Five features and three guarantees |
| 5–10 | Estimate | 25,000 reads a second at the peak against 500 orders: two different problems |
| 10–20 | Draw the request path and the services | Edge, gateway, catalogue, cart, order, inventory, payment |
| 20–35 | Go deep on checkout | The saga, its failures and what undoes each step |
| 35–42 | Flash sale, or search and caching | The hot row and what protects it |
| 42–45 | What breaks next, and what you would measure | The first limit at ten times the load |

## 17.3 The estimate, worked out

- 1 million daily users × 25 reads ÷ 86,400 seconds ≈ 290 reads a second on average. The design point for a sale is 25,000.
- 100,000 orders a day ÷ 86,400 ≈ 1.2 a second on average. The flash-sale design point is 500, about 430 times more.
- With about 80 % of reads answered by the CDN and the edge cache, about 5,000 a second reach the services.

**What it tells you:** browsing is a caching problem and checkout is a correctness problem. They want different stores, different scaling
and different failure behaviour. That sentence justifies the split into services better than "microservices scale".

## 17.4 The trade-off at the centre: checkout across three services

Stock, payment and the order live in three databases, so one transaction cannot cover them.

| Option | Gives | Costs |
|---|---|---|
| One database for all three | One ordinary transaction; the simplest correct answer | The stock hot spot, the order history and payments share one primary and one release cycle |
| Two-phase commit | Atomic across databases | Locks are held while waiting for the slowest participant; an external payment provider cannot take part at all |
| Saga by choreography | No central component | The checkout exists only as a chain of events; "where is order 7?" has no single answer |
| **Saga by orchestration** (chosen) | One place holds the state and the undo steps | order-service must survive its own crash, hence the recovery job |

Say aloud that for a small shop the one-database answer is the better one. The reasons for the choice are in
[ADR 0004](adr/0004-orchestrated-saga-for-checkout.md).

## 17.5 Deep dives, with answers

**How do you stop two buyers getting the last unit?** One conditional statement: reduce `available` only where enough is left. The database
serialises the two updates on the row; the second changes nothing, and that is the answer "out of stock". Reading first and writing afterwards leaves
a gap between the two.

**The payment call times out. Was the customer charged?** Unknown, and the design must accept that. The request carries an idempotency key, so asking
again returns the original outcome instead of charging twice. The order stays pending until the answer is known, and a charge that arrives for a
cancelled order is refunded.

**How does an event leave a service without being lost?** It is written to an outbox table in the same transaction as the change, and a relay sends it
afterwards ([ADR 0005](adr/0005-transactional-outbox-with-a-polling-relay.md)). The relay may send twice, so every consumer remembers the event ids it has handled.

**Ten thousand people want one product.** The cache absorbs the reads. The writes still meet on one row, so the gateway limits
how fast one product can be put into carts and how often one customer can check out, before that crowd reaches the database; the next step is to split the stock of that product over several rows, at the price of a harder "is any left?".

**Why Kafka and RabbitMQ?** An order event is a fact with many readers, who may want to read it again. An e-mail is a job for one worker, with delayed
retries. One broker can do both; the price is building the missing half yourself ([ADR 0006](adr/0006-kafka-for-events-rabbitmq-for-work-queues.md)).

## 17.6 Follow-up questions

| Question | Short answer |
|---|---|
| Search is down. Can people still buy? | Yes. The gateway answers 503 for search at once; browsing, cart and checkout do not depend on it |
| The price changed while the item was in the cart. | The cart shows current prices, and checkout works from a snapshot, so the customer pays what the order shows |
| How do you find an order that is stuck? | A pending order older than its limit is picked up by the recovery job from its last recorded step ([runbooks](15-runbooks.md)) |
| What fails at ten times the load? | The primary database of orders: read replicas for history first, then sharding by customer |
| How do you know it is healthy? | Service levels measured at the gateway, with alerts on how fast the error budget is spent ([observability](13-observability-and-slos.md)) |

## 17.7 Common mistakes

- Drawing fifteen services before saying which two guarantees matter.
- Saying "exactly once" without naming the key that removes the duplicates.
- Putting stock in a cache and treating the cache as the truth.
- Sizing for the average: 1.2 orders a second needs no design at all.
- Describing only the path where everything works. Most of the marks are in the timeout.

## 17.8 Watch and try it

The [animated walkthrough](walkthrough/index.html) plays each of these situations: the checkout that succeeds, out of stock, a declined payment, a
payment timeout, the flash sale and a failing dependency. To cause them yourself, start the [local stack](../deploy/compose/README.md).
