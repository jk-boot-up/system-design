# 0005 All decisions follow the database clock

## Context

Clocks of servers differ by milliseconds when all is well and by minutes when time synchronisation has stopped. Leases compare times written by one computer with times read by another. A node that is one minute fast would fire
every job a minute early and take over leases that still run.

## Options

| Option | Error | Cost |
|---|---|---|
| Trust each node's clock | whatever the worst clock is; it can also jump | none, until it goes wrong |
| Ask the database before each decision | the round trip | one query per 10 ms tick and node |
| Hybrid logical clocks | orders events, but does not say when it is nine o'clock | does not answer this question |
| **Measure the distance to the database clock, count on with the monotonic timer** | **half a round trip** | five small queries every 3 s |

## Decision

`DbClock` asks the database for its time five times and keeps the sample with the shortest round trip. The database wrote its answer somewhere inside that trip, so taking the middle is wrong by at most half of it. In between,
`System.nanoTime()` counts on; it does not jump when somebody corrects the clock. Leases are written and compared inside the database only, with `now()`.

The computer's own clock is compared and reported (`scheduler_clock_skew_ms`), never used.

## Consequences

- In the local stack one node runs with a clock that is ten minutes wrong, on purpose, and its jobs fire on time. A test does the same in both directions.
- A failover to a replica may bring another clock. The next round, 3 seconds later, follows it. A time that goes back does not fire anything twice, because the job row has already moved on.
- If the database clock itself is wrong, everything is wrong together. One clock is easier to watch than fifty.

## When to choose differently

A scheduler that spans regions with several independent databases needs clocks with a known error bound, or it must accept that two regions disagree by some milliseconds and give each job one home region.
