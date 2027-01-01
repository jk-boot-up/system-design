# 15 Runbooks

`psql` here means `docker compose -f deploy/compose/compose.yaml exec postgres psql -U auction auction`. In production use a role that can only read, until you really must write.

## Bids fail

1. Which code? `BUSY`: go to "One auction is too hot". `OUTCOME_UNKNOWN` or `TRY_AGAIN`: the database is slow or away.
2. Who holds a lock?

```sql
SELECT pid, state, now() - xact_start AS age, wait_event_type, left(query, 80) FROM pg_stat_activity WHERE datname = 'auction' ORDER BY xact_start;
```

3. A transaction older than 10 s should not exist (`idle_in_transaction_session_timeout`). If a person opened it, ask them to close it, or end it with `pg_terminate_backend(pid)`.
4. Bidders lose nothing: retries with the same key are safe. Do **not** delete bids to "clean up".

## Auctions do not end

1. Are there any?

```sql
SELECT id, ends_at, clock_timestamp() - ends_at AS late FROM auction WHERE status = 'OPEN' AND ends_at < clock_timestamp() ORDER BY ends_at LIMIT 20;
```

2. If yes, look for the closing job's errors in the logs of all nodes. One node is enough to end everything.
3. If one row is always locked, see "Bids fail", step 2.
4. Restarting nodes is safe. Never set `status` by hand: the order for the payment would be missing. A single bid on the auction (it will be refused) also ends it properly.

## Orders do not reach settlement

```sql
SELECT id, dedupe_key AS auction, attempts, next_attempt_at, payload FROM outbox WHERE topic = 'settlement' ORDER BY created_at LIMIT 20;
```

- **Connection refused, 5xx**: get the settlement service running. The rest happens by itself; the longest wait is 5 minutes. To hurry: `UPDATE outbox SET next_attempt_at = clock_timestamp() WHERE topic = 'settlement'`.
- **401**: the secrets of the two services differ, or a clock is wrong by more than 5 minutes.
- **409**: there is a settlement for this auction with another buyer or amount. This must never happen. Stop, keep both records, and find out why before you change anything.

## One auction is too hot

1. Find it: the most bids in the last minute.

```sql
SELECT auction_id, count(*) FROM bid WHERE placed_at > clock_timestamp() - interval '1 minute' GROUP BY 1 ORDER BY 2 DESC LIMIT 5;
```

2. The other auctions are fine: mailboxes are separate, and one auction uses one connection per node.
3. Send this auction's bids to one node (a rule on the path at the ingress). The batches get larger and the nodes stop competing for the lock.
4. If that is not enough, raise `AUCTION_MAX_BATCH`. More nodes do not help.

## Redis is away

Nothing is urgent. Bids are not affected. Viewers get news at most about 2 s late through the re-read. Restart Redis; it has no data. The nodes connect and subscribe again by themselves.

## The database was away when auctions should have ended

All of them end in the first second after the return, without the bids that were refused in between. Decide quickly whether that is fair. If the outage was announced and lasted minutes, move the ends **before** you let the nodes back in:

```sql
UPDATE auction SET ends_at = ends_at + interval '30 minutes' WHERE status = 'OPEN' AND ends_at < clock_timestamp() + interval '5 minutes';
```

Then start the nodes and tell the bidders. This statement is safe because only open auctions change.

## A winner does not pay

The settlement is `UNPAID` after three refusals. The next bidder is in the history:

```sql
SELECT bidder, max(max_amount) FROM bid WHERE auction_id = 42 AND bidder <> 'the-winner' GROUP BY bidder ORDER BY 2 DESC LIMIT 1;
```

Offering the item to them is a decision of the seller. There is no code for it.

## Compare sales and settlements

Count `SOLD` auctions of yesterday in one database and settlements by `sold_at` in the other. The difference must be exactly the orders that still wait in the outbox. Look up single ones with `GET /internal/v1/settlements/{auctionId}`.
