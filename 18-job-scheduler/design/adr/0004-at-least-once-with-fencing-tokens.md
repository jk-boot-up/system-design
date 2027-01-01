# 0004 Run at least once, and make the second run harmless

## Context

A worker takes a task and falls silent. Is it dead, slow, or cut off? From outside these look the same. If the scheduler waits for ever, a dead worker's task is never done. If it gives the task to somebody else, the
first worker may still be working.

## Options

| Option | What can go wrong | Cost |
|---|---|---|
| At most once: never try again | a crash loses the task | cheap; right for work that is worthless when late |
| "Exactly once" | cannot be promised for effects outside our database: the crash can come between the effect and its record | a distributed transaction with every target |
| At least once with a lease | the same task may run twice, even at the same time | targets must cope with repeats |
| **At least once with a lease and a fencing token** | **as before, but an old attempt cannot overwrite a newer one** | targets store the highest token they have seen |

## Decision

A claim gives a lease of 15 seconds and a **fencing token**: the next value of one database sequence, so a later claim always has a larger number. The worker extends its leases every 5 seconds. When the lease runs out
the attempt counts as failed and the task is claimed again, with a larger token.

The token is checked in three places. The scheduler accepts the end of an attempt only with the current token. Heartbeats with an old token are not extended, which tells the worker to stop. And the worker sends the token to
the target, which refuses anything smaller than the largest it has seen. Only that last check protects the target: the other two cannot reach a write that is already on its way.

The target gets a second value, the **effect key** (`run/task`), which is the same for all attempts. It answers another question: not "are you still allowed?" but "was this already done?".

## Consequences

- `./run.sh demo` shows it with a container that is really frozen: with the token the late write is refused, without it the old result replaces the new one.
- A lease that ran out costs an attempt. Otherwise a task that crashes its worker would crash one after the other, for ever.
- The lease length is a trade: shorter finds dead workers sooner, longer forgives pauses. With heartbeats every third of the lease, two can get lost without harm.
- A target that can do neither check, such as an e-mail server, will sometimes see a repeat. The document says so instead of promising otherwise.

## When to choose differently

If the effect is in the same PostgreSQL database, write it in the same transaction as the end of the attempt; then it really happens once. If a repeat is worse than a loss, set `maxAttempts` to 1.
