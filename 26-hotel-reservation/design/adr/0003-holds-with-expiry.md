# 0003 — A hold takes the rooms before the payment, and ends by itself

## Context

Paying takes from two seconds to several minutes. The room must not go to somebody else in that time, and it must not be blocked for ever by
a guest who closed the browser.

## Options

| Option | What it costs |
|---|---|
| Take the room only after the payment | Two guests pay for the last room; one gets an apology and a refund |
| Keep a transaction open while the guest pays | A database connection and the row locks for minutes; twelve slow guests stop a node |
| A key in Redis that expires | Two sources of truth: the key can vanish while the counter still counts it |
| A row with `expires_at` in the same database | A job is needed that tidies up; the counters and the hold change in one transaction |

## Decision

The hold is a reservation in status `HELD`, with `expires_at` ten minutes ahead, and the rooms are counted in `held`. Two things end it:

- a sweeper on every node, every two seconds;
- **the next guest**: when a booking finds the nights full, it first ends overdue holds that overlap with its stay and tries once more. So a stopped sweeper never costs a sale.

Both lock the reservation and look again before they change it, because the guest may be paying at this very moment. A guest may have three open holds.
One advisory lock per guest makes the count reliable even when twelve requests arrive together.

## Consequences

- While the guest pays, the status is `PAYING` and time alone cannot end it ([0004](0004-payment-outside-the-transaction.md)).
- A hold looks "taken" to the search. A robot with many accounts could block rooms; that is a matter for the gateway and for a card check before the hold.
- After a declined card the guest has at least two more minutes, even if the ten are over.

## When to choose differently

- If payment is due at the hotel, the hold is not needed: confirm at once and rely on the cancellation deadline.
- For a flash sale use one or two minutes and a waiting line in front.
