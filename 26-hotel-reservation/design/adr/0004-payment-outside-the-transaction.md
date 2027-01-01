# 0004 — Ask the provider outside any transaction, and treat silence as "unknown"

## Context

The payment provider is another company behind a network. A request can be approved, declined, or get no answer. No answer does not mean "not
paid": the money may have moved and only the reply was lost. The process can also die between the charge and our own commit.

## Options

| Option | What it costs |
|---|---|
| Charge inside the database transaction | Row locks on wanted nights for as long as the provider takes; a rollback cannot undo a charge |
| Treat a timeout as declined | The room is given away although the guest has paid |
| Treat a timeout as approved | Guests stay for free |
| Two-phase commit with the provider | No card provider offers it |
| Write the intention, charge, write the result, and settle doubts later | One more status and a job; the guest may have to wait a few seconds |

## Decision

1. A short transaction sets `PAYING`, with a payment key made of the reservation and the attempt: `…:1`.
2. The provider is called with this key. No transaction is open and no connection is held.
3. A second short transaction writes the result. It changes something only if the status is still `PAYING` and the key is still the same.

A timeout, a refused connection, status 500 or an unreadable body all mean `UNKNOWN`. The reservation stays `PAYING`, **with its rooms**, and the
guest gets `202`. The reconciler then asks the provider to *settle* the key. If the key was charged, it hears that. If not, the
provider closes the key, so that a request which is still travelling will be refused. Only after that is it safe to let the guest pay again.

Just asking "was this charged?" is not enough: the answer can be "no" one moment before the charge arrives.

## Consequences

- During an outage of the provider, rooms stay blocked that nobody has paid for. That is the cheaper mistake, and `hotel_payments_waiting` shows how many there are.
- Refunds use the same pattern: the cancellation is committed at once with `refund_state = PENDING`, and a job repeats the refund until the provider confirms it.

## When to choose differently

- If the provider has no "close this key" call, wait for longer than its longest delay, then look, and be ready to refund.
- If it sends signed notifications, take them as a faster path to the same `settle` code, and keep the reconciler for the ones that get lost.
