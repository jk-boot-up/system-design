# 0005 Whoever holds the lock and sees that the time is over ends the auction

## Context
An auction must end once: one winner, one order for the payment. Nodes come and go. Late bids arrive at the same moment as the ending.

## Options

| Option | What it costs |
|---|---|
| One leader node with timers | An election, and a gap of some seconds when the leader dies. A paused old leader can still wake up and close |
| Delayed message in a queue | The end moves with every late bid, so old messages arrive too early and must be recognised. A queue delivers at least once, so the guard on the row is needed anyway |
| **Every node asks for due rows, `FOR UPDATE SKIP LOCKED`** | One cheap query per node every 200 ms on a small partial index |
| Only when somebody looks (lazy) | Nothing to run, but an auction that nobody opens never ends and nobody pays |

## Decision
Every node runs the job. A row is ended only if it is still `OPEN` and its time is over, under the row lock. The new status, the order for the payment and the notices are
saved in one transaction.

A batch of bids that finds the time over ends the auction as well, with the same method. This is not decoration. `SKIP LOCKED` passes over busy rows, so a flood of late
bids could otherwise keep the row locked each time the job looks.

## Consequences
- "Exactly once" is not a feature of a queue here. It is the change from `OPEN` to `SOLD` under a lock, which can happen only once.
- The delay of an ending is at most about 200 ms plus one transaction. `auction_close_lag_seconds` measures it.
- With 20 nodes there are 100 small queries a second. If that ever matters, a node can ask less often.

## When to choose differently
With an owner per auction in memory, the owner closes, because it knows the end. With millions of endings in the same minute, split the due auctions by number over the nodes,
so that they do not all read the same start of the index.
