# ADR 0002: The idempotency key is part of the operation

## Context

Shoppers press twice, shops repeat requests after a timeout, load balancers repeat them on their own. The two copies may arrive in the same millisecond on two nodes, or an hour apart. Whatever we do must also hold when the process dies in the middle.

## Options

| Option | What a repeat gets | What it costs |
|---|---|---|
| Key in Redis with an expiry | The stored response | A second store that must agree with the first. If Redis loses the key, or it expires before the shop's last retry, the card is charged twice |
| Own table with key, state and stored response | The same bytes as before | States "in progress" and "done", a lock time, and a rule for a process that dies while "in progress": is it safe to start again? |
| **Key as a unique column of the operation** | The present state of the same operation | A repeat may see `CAPTURED` where the original saw `CAPTURING`; the caller must treat the answer as a state and not as a receipt |
| Natural key, for example the order number | The same payment | A second attempt with another card for the same order is impossible, and so are two equal partial refunds |

## Decision

`operation.idempotency_key`, unique together with the merchant. The row is inserted in the transaction that also creates the payment or reserves the refund. When two requests race, the second insert waits on the index until the first transaction ends: if it commits, the second one uses its row; if it rolls back, the second one goes ahead.

The hash of the request is stored too. The same key with another amount is a mistake in the shop's code and gets `422`; answering it with the old payment would hide the mistake.

Refusals are not stored. A key that was refused with 409 or 422 can be used again, because nothing has happened under it.

## Consequences

- There is no "in progress" state and no clean-up of it. The crash between key and payment cannot happen: they are one commit.
- Keys never expire. They cost about 40 bytes and one index entry for each operation, and a retry after a week is still safe.
- Returning the present state is more useful than returning the old bytes: a shop that repeats its request after a `202` learns that the payment is captured by now.
- Checked by 40 simultaneous requests in a test and 20 across two nodes in the smoke test: one payment, one capture at the provider.

## When to choose differently

When the response cannot be rebuilt from stored state (it contained a one-time secret, for example), store the response. When many unrelated services need the same protection and have no common operation table, a shared key table in each service's database is the reusable form. Redis alone is fine where a rare repeat only annoys, such as sending a notification.
