# 0001 Reserve identifier time, not only a worker number

## Context
A Snowflake identifier is unique as long as no two processes use the same worker number for the same millisecond. Worker numbers have to be reused: there
are 1024 of them, and every deployment starts new processes. So one process must stop before another begins, although neither can see the other, their
clocks differ, and either can be frozen for a minute by a garbage collection, a virtual machine migration or a closed laptop lid.

## Options
| Option | What it costs |
|---|---|
| Fixed number for each machine, from configuration | No coordination, but a copied configuration file gives duplicates silently, and automatic scaling needs somebody who hands out numbers |
| Lease on the number: "worker 7 is mine until 10:00:20", checked against the clock before use | One database row. Between the check and the use the process can freeze; a clock that is slow keeps a lease alive that has ended for everybody else |
| Lease plus a fencing token, checked by whoever stores the identifier | Correct, but every table that ever stores an identifier would have to check the token |
| **Reserve a window of identifier time**: "worker 7 may give out identifiers whose time lies before 10:00:20" | One database row, the same as the lease. A node whose clock is wrong refuses to work |

## Decision
The database row holds `reserved_until`. A node raises it first and only then gives out identifiers with an earlier time. The next holder starts at the
old value. The check is on the time that goes *into the identifier*, not on the time of day, so there is no gap between check and use: a process that wakes
up after an hour finishes its calculation with a time inside its own window, and that identifier belongs to nobody else.

`ClusterSimulationTest` runs five nodes on three numbers with clock jumps, freezes, crashes and lost answers. With the reserved window there is no
duplicate in any of twelve seeds. The same trouble against a lease that covers only the number (seeds 1 to 12) gave 17 duplicates among about 640,000 identifiers,
in three of the twelve runs. So nine runs out of twelve would have looked perfect: this fault hides well. The test asserts that the weak design does fail,
so we know that the simulation is hard enough.

## Consequences
- **Clocks decide only whether we can work, never whether we are right.** This also holds for the clock of the database.
- A node lives through a database outage of at most the reserved window: 60 seconds, less up to 10 seconds since the last renewal.
- A killed node's number rests until its window ends. With 1024 numbers and 60 seconds that is no problem: 1024 crashes a minute would be.
- A database failover that forgets a committed row breaks the promise. The database needs a synchronous standby.

## When to choose differently
With a fixed set of machines that carry their number in hardware or in a StatefulSet name, and clocks that are never set back across a restart, configuration
is enough. If duplicates are tolerable (trace identifiers), use random bits and no coordination at all.
