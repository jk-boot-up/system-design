# ADR 0003: Write the intention, call, write the outcome

## Context

Charging a card is a call to another company. Our database and theirs cannot commit together. Between the two there are always moments when the process can die, and the answer can be lost although the money moved.

## Options

| Option | If we die at the worst moment | What it costs |
|---|---|---|
| Call first, then store | The card is charged and nobody knows | Nothing until it happens, then a shopper calls the bank |
| Open a transaction, call, commit | The same: the rollback removes our record, not the charge | And a connection is held during the call. With a pool of 10 and calls of 2 s, a slow provider limits a node to 10 / 2 = 5 calls a second |
| **Store the intention, commit, call, store the outcome** | The intention stays; recovery repeats it with the same key | One more commit for each call, and a state "not known" that everybody has to handle |
| Two-phase commit with the provider | Nothing is lost | No card provider offers it, and it would block both sides on each other's failures |
| A workflow engine | The engine repeats the step | Another cluster and another database, for two steps. The provider still needs a key |

## Decision

The third. The operation's id is the provider's idempotency key and never changes between attempts. The answer is one of `Succeeded`, `Failed` or `Unknown`; every timeout, broken connection, 5xx and 4xx that we do not understand is `Unknown`. `Unknown` changes nothing in the books and is retried 12 times over about 37 minutes, then parked for the webhook or the report.

An authorization older than five minutes is looked up and not repeated: the shopper is gone.

## Consequences

- "Exactly once" is built from two halves: we deliver at least once, and the provider acts once for each key. **If a provider has no idempotency keys, this design is not enough.** Then recovery has to look the payment up first, and there remains a window that only the report closes.
- Every caller has to understand `202`. This is the price of not lying.
- The connection pool stays small. During a payment a connection is needed for a few milliseconds at a time.
- At most 64 calls are open on a node. When the provider is slow, further payments stay `PENDING` at once instead of piling up threads and memory.
- `OperationId` is visible on both sides, which makes support easy.

## When to choose differently

If the other side is your own database, use one transaction. If there are many steps with waits of days and human decisions (onboarding a merchant, a dispute), a workflow engine earns its keep.
