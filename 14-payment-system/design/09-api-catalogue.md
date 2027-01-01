# 09 API

All bodies are JSON. Amounts are whole numbers in the smallest unit of the currency. Merchants send `Authorization: Bearer sk_…`. Unknown fields are refused.

## For merchants

| Address | Does | Success |
|---|---|---|
| `POST /v1/payments` | Authorize, and capture unless `"capture": "manual"` | 201, 202, 200 |
| `GET /v1/payments/{id}` | State and all operations | 200 |
| `GET /v1/payments?before={id}&limit=20` | Latest payments, newest first | 200 |
| `POST /v1/payments/{id}/capture` | Take the reserved money, optionally less: `{"amount": 400}` | 201, 202, 200 |
| `POST /v1/payments/{id}/void` | Give the reservation back | 201, 202, 200 |
| `POST /v1/payments/{id}/refunds` | Refund `{"amount": 400}`, or the rest without a body | 201, 202, 200 |
| `GET /v1/payments/{id}/ledger` | The lines this payment has written | 200 |
| `GET /v1/balance` | What we owe, for each currency | 200 |
| `POST /v1/payouts` | `{"amount": 9680, "currency": "EUR"}` | 201, 200 |

Every `POST` needs an `Idempotency-Key` of 8 to 100 printable characters.

```
POST /v1/payments
Idempotency-Key: order-7781
{"orderId": "7781", "amount": 1250, "currency": "EUR", "cardToken": "tok_…", "capture": "automatic"}

201 Created
{"id": "…", "orderId": "7781", "status": "CAPTURED", "amount": 1250, "captured": 1250, "refunded": 0, "refundPending": 0,
 "currency": "EUR", "display": "12.50 EUR", "operations": [{"type": "AUTHORIZE", "status": "SUCCEEDED", "resolvedBy": "API", …}, …]}
```

## What the codes mean to a shop

| Code | Meaning | What the shop does |
|---|---|---|
| 201 | The provider gave a certain answer. Look at `status`: a declined card is also a 201 | Ship, or show the refusal |
| 202 | Not known yet. `Retry-After: 2` | Show "being confirmed", ask again or wait for the event. **Do not** start another payment |
| 200 with `Idempotent-Replay: true` | This key was used before; this is the present state | The same as above |
| 409 | Not possible in this state, or not enough balance | Read the payment, decide |
| 422 | The request is wrong, or the key belongs to another request | Correct it |
| 503, or no answer at all | We could not write anything down, or you cannot know | Repeat with the **same** key |

Errors are problem documents (RFC 9457) with a stable `code`: `idempotency_key_needed`, `idempotency_key_reused`, `invalid_request`, `not_allowed_in_state`, `amount_out_of_range`, `insufficient_balance`, `payment_not_found`, `unauthenticated`, `unreadable_body`, `temporarily_unavailable`.

## For the provider

`POST /v1/webhooks/provider` with `Provider-Signature: t=<seconds>,v1=<HMAC>`. The answer `200` carries what the event did: `APPLIED`, `ALREADY_KNOWN`, `DUPLICATE`, `CONFLICT` or `UNMATCHED`. A conflict is also a 200: sending it again would not help. `401` for a bad signature, `5xx` when we could not store it; then the provider delivers again.

## For operators

Needs the operator key and is reachable from the internal network only.

| Address | Does |
|---|---|
| `POST /v1/operator/merchants` | New merchant; the answer has the API key, once |
| `GET /v1/operator/audit` | Five questions to the books, and the platform's balances |
| `GET /v1/operator/waiting` | Pending and parked operations, age of the outbox |
| `POST /v1/operator/reconciliations` | `{"date": "2026-12-07"}`: compare a day, now or again |
| `GET /v1/operator/breaks` | Open differences |
| `POST /v1/operator/breaks/{id}/resolve` | `{"target": "WRITE_OFF" or "PROVIDER_RECEIVABLE", "note": "why"}` |
