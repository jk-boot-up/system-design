# 10 Events

Topic `payment.events`, key = payment id, value = JSON. Headers: `event-id`, `type`, `sequence`.

| Type | When |
|---|---|
| `payment.authorized`, `payment.declined` | The authorization has a certain answer |
| `payment.captured`, `payment.capture_failed` | Money was taken, or was not |
| `payment.voided`, `payment.void_failed` | The reservation is gone, or is not |
| `payment.refunded`, `payment.refund_failed` | Money went back, or did not |

```
{"eventId": "…", "type": "payment.captured", "occurredAt": "…", "paymentId": "…", "merchantId": "…", "orderId": "7781", "operationId": "…",
 "status": "CAPTURED", "currency": "EUR", "amount": 1250, "operationAmount": 1250, "captured": 1250, "refunded": 0}
```

## What a consumer can rely on

- **At least once.** The relay deletes a row after Kafka has confirmed it. Dying in between sends it again, with the same `event-id`. Drop ids you have seen.
- **In order for one payment.** Same key, same partition, one relay at a time. If a batch is sent again, older events can appear after newer ones once more; `sequence` grows with every event, so ignore anything not larger than the last one for that payment.
- **Complete.** An event carries the totals after the change, not only the change. A consumer that missed one is right again with the next.
- **After the fact.** The event was stored in the transaction that changed the payment. There is no event for something that was rolled back.

## Webhooks from the provider

`authorization`, `capture`, `void` and `refund`, each `.succeeded` or `.failed`, with `id`, `operationKey`, `amount`, `currency` and `providerRef` or `code`. Other types are stored as `UNMATCHED` and answered with 200.
