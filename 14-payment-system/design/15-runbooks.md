# 15 Runbooks

Before anything else: **a pending payment is not a failed payment.** Never set one to failed by hand to make a list shorter. Never send a shopper's payment again under a new key.

## The provider does not answer

*Signs:* unknown share up, `payment_operations_pending` grows, shops see `202`.

1. Look at `payment_provider_answers_total`: `timeout` and `http_5xx` mean the provider; `not_reachable` can be our own egress or DNS; `no_free_place` means it is slow and all 64 places are taken.
2. Check the provider's status page. If it is them, do nothing to the payments: orders are stored and recovery will work them off. The pauses are randomised, so the return is no stampede.
3. Tell the shops that `202` will take longer. Shoppers who wait more than five minutes get `authorization_expired` instead of a late charge.
4. Afterwards pending should fall to normal within ten minutes, the longest pause. Operations older than about 37 minutes are parked; see the next entry.

## Operations are parked

*Signs:* `payment_operations_parked` above zero.

1. Nothing is lost. The next settlement report resolves them if money moved.
2. If it did not move, the report will not mention them. Ask the provider's console with the operation id. To let recovery try again after an outage:
   `UPDATE operation SET attempts = 0, next_attempt_at = now() WHERE status = 'PENDING' AND next_attempt_at IS NULL;`
   This is safe at any time: the same key is sent again.

## A webhook contradicts us

*Signs:* `payment_webhooks_total{outcome="conflict"}`, or `CONTRADICTED` after a report.

1. Read the event: `SELECT * FROM webhook_event WHERE outcome = 'CONFLICT' ORDER BY received_at DESC;`
2. Compare with the provider's console. The state there is what the shopper's bank sees.
3. If they took money that we called failed, refund it there, or resolve the break to `PROVIDER_RECEIVABLE` when they return it. Tell the shop.
4. Find out how a refusal could be wrong. This is a defect on one of the two sides, not bad luck.

## The audit says no

1. Stop payouts at the edge. Taking payments can go on.
2. Which question failed? "Checkpoints agree with the lines": delete the checkpoints (`DELETE FROM balance_checkpoint;`); balances are then summed from all lines, slow and right, and the next checkpoint starts from the beginning. "Payments agree with the ledger": somebody changed a payment by hand; find it with the query in `LedgerStore.audit`.
3. Correct the ledger only with a further journal. The triggers refuse anything else, and that is intended.

## The report has breaks

1. `GET /v1/operator/breaks`. `MISSING_AT_PROVIDER` from late in the day usually closes itself with the next report; wait one day.
2. `AMOUNT_DIFFERS`: ask the provider. A cent of rounding is written off; a repeated difference is a contract question.
3. `UNKNOWN_HERE`: another system using the same provider account, a double charge, or a payment lost in a database failover. Look for the amount and time in the shop's orders before you decide.
4. Resolve with a note that somebody will understand in a year.

## The outbox grows

*Signs:* `payment_outbox_age_ms`. Kafka is away or refuses writes. Payments are not affected: the relay gives up at the first event that cannot be sent, after three seconds, and tries again. When Kafka is back the relay sends 500 rows at a time. Consumers will see some repeats; that is allowed.

## Database failover

The API answers `503` for about half a minute. Afterwards run nothing by hand: recovery picks up every pending operation. If the new primary was an asynchronous copy, run reconciliation for today and look for `UNKNOWN_HERE`.

## Restore from a dump

A dump copies `journal_line.xid`, but a new cluster counts transactions from the start, so horizons would be wrong. With the service stopped, before the first write: `DELETE FROM balance_checkpoint;` and raise the cluster's transaction counter above `SELECT max(xid) FROM journal_line` (`pg_resetwal --epoch` and `--next-transaction-id`, on the stopped cluster). Standbys and point-in-time recovery do not need this. It has not been rehearsed here.
