# 0002 One clock, read after the lock is held

## Context
"In time or too late" decides who owns something. The bidder's clock can be set by the bidder. The clocks of the nodes differ by milliseconds, and after a
fault by more. And a bid may wait, in a mailbox or for the lock, while the end passes.

## Options

| Option | What it costs |
|---|---|
| Time sent by the client | Anyone can bid yesterday |
| Time of arrival on the node | Two nodes disagree. A bid with an earlier time can commit after the auction was closed, and then the ending has to be undone |
| `now()` in the transaction | It is the start of the transaction, so it is too old by the whole wait for the lock |
| `clock_timestamp()` in the locking `SELECT` | One round trip less, but PostgreSQL computes it before it waits for the lock. The test measured more than 300 ms of error with a lock held for 600 ms |
| **`clock_timestamp()` as the next statement** | One more round trip per batch, a fraction of a millisecond |

## Decision
The time is read from the database in a statement of its own, after the lock is held. The closing job uses the same clock. The API does not know a time field:
a request that sends one is refused with 400, so nobody believes that it is used.

A bid counts when it is **put in order**, not when it was sent. Within one auction time never goes back: if the database moves to a machine whose clock is
behind, the time of the last event is used instead.

## Consequences
- A bid that arrives 5 ms before the end and waits 20 ms is too late. The rule is simple and the same for all, and because of the extension
  ([0004](0004-extend-instead-of-hard-end.md)) the last milliseconds rarely decide anything.
- Closing and bidding can never disagree, because they use the same lock and the same clock.
- The countdown in the browser is only a display. The server sends its own time at the start of each stream and with each heartbeat, and the page counts from that.
- The tests move this clock forward without waiting.

## When to choose differently
With an owner in memory, the owner's own clock is enough, as long as it writes the time into the log that is replayed. Where a law demands the time of arrival,
stamp it at the edge with synchronised clocks, and delay the ending until everything that arrived before has been decided.
