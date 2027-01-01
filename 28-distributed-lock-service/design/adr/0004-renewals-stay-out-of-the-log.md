# 0004 Renewals are confirmed by a majority but not written down

## Context

Renewals are by far the most frequent request: 15,000 a second for 50,000 sessions, against about 4,000 changes. They change nothing except a
deadline. But they are also promises: a client that was told "renewed" relies on it.

## Options

| Option | Good | Cost |
|---|---|---|
| Write each renewal to the log | Every node knows every deadline | 15,000 more entries a second; the log grows almost five times as fast, and all of it is out of date after seconds |
| The leader notes it in memory and answers at once | Free | A leader that was replaced without noticing keeps promising leases that its successor is ending |
| **The leader notes it in memory and answers after a majority has confirmed that it still leads** | No disk write; one round of small messages serves every request that waits | One round trip of delay; a new leader knows no deadlines |

## Decision

A renewal moves the deadline in the leader's memory and then waits like a linearizable read ([0005](0005-reads-prove-leadership.md)). The end of a
lease *is* written to the log, as the command `ExpireSession`, because it changes who holds a lock.

## Consequences

- Fifty renewals leave the log and the disk untouched (`renewalsDoNotTouchTheLog`).
- Why this is safe: the majority that confirmed the leader and the majority that later elects another one share a node. That node confirmed first and
  voted later. So the new leader took over after the renewal arrived, and the full lease it grants ends later than the one the client counts on.
- Once the leader has decided that a lease is over, it refuses a renewal that comes too late, even before the decision is committed.

## When to choose differently

If leases last hours rather than seconds, write them down. There are few renewals then, and a new leader should not start all of them again.
