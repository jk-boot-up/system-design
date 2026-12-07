# 15 Runbooks
**Queue is backing up**
1. SQL: due `PENDING` count and oldest age. Are dispatchers running (`notify.dispatcher-enabled`) and claiming? Look for `SENDING` rows with expired leases.
2. Providers slow? `notify_deliveries_total{result="retry"}` high → provider outage: failover tries the next provider already; if all are down, deliveries wait (backoff up to 5 min) — nothing is lost.
3. Scale dispatcher pods; if the database is the limit, raise `batch-size` carefully or partition (ADR 0001).
**DEAD deliveries**: `GET /api/v1/deliveries?status=DEAD`; read `reason`; fix the cause (provider credentials, template); `POST /deliveries/{id}/retry` (202). Bulk: loop over the list. A `FAILED` delivery had a permanent error (bad address): fix the user's preferences, then retry it.
**A user did not get a message**: `GET /notifications/{id}`: SUPPRESSED reason (opt-out, quiet hours, rate limit, no address) or delivery status and last error. Quiet hours delay, they do not drop.
**Duplicate message reported**: look for a worker crash (pod restarts) near `sent_at`; the provider message ids differ per attempt unless the provider de-duplicates on the delivery id.
**Provider change**: add a `ChannelProvider` bean for the channel; ordering decides failover order; deploy; watch `retry`/`failed` rates.
**Idempotency conflict (422 IDEMPOTENCY_KEY_REUSED)**: the caller reuses a key for a different request: caller bug.
