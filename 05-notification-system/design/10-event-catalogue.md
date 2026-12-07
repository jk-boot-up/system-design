# 10 Event and message catalogue
No broker: the outbox table is the queue (ADR 0001). Messages that matter:
| Name | Medium | Shape | Guarantee |
|---|---|---|---|
| Notification request | `POST /api/v1/notifications` + `Idempotency-Key` (8–128 chars) | `{userId, template, params, priority?, channels?}` | exactly one notification per key (replay returns it) |
| Delivery job | row in `deliveries`, status PENDING | one per (notification, channel), `UNIQUE (notification_id, channel)` | created atomically with the notification |
| Provider send | `ChannelProvider.send(Message{deliveryId, channel, address, subject, body})` | the **delivery id is the provider-side idempotency key** | at least once overall; a duplicate is possible only if a worker dies between the provider's success and our `SENT` |
| Metrics | Prometheus | `notify_deliveries_total{channel,result}` with results sent, failed, retry, dead | |
| Future events (not built) | `notification.sent`, `notification.failed`, provider delivery receipts via webhook | | would let callers react and would close the "sent ≠ delivered" gap (open item) |
