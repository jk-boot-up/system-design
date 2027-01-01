# 0001 Wait in memory with a timing wheel, keep the truth in the database

## Context

A job must fire at its time, and "its time" may be next second or next year. Something has to wait. The database is the only thing that survives a crash, so it
must know every fire time. The question is what turns "the clock reached 09:00:00.000" into action, and how often that something bothers the database.

## Options

| Option | Lateness | Cost |
|---|---|---|
| Poll the due jobs every second | 0 to 1000 ms, on average 500 ms | one indexed query per second and shard group, also when nothing is due |
| Poll every 10 ms | 0 to 10 ms | 100 queries per second and node, almost all of them empty |
| Delayed queue (Redis sorted set, or a broker with delays) | small | a second store that must agree with the first; changing or pausing a job means finding its message again |
| Load the next minute, wait in a binary heap | a few ms | taking one out costs more as the heap grows; cancelling needs a search or extra bookkeeping |
| **Load the next minute, wait in a hierarchical timing wheel** | **a few ms** | one query per 10 s and node; own code of 175 lines |

## Decision

Each node loads the fire times of the next 60 seconds of its shards into a hierarchical timing wheel with a tick of 10 ms and four levels of 64 slots. A load every
10 seconds reads only the new slice at the far end, plus anything that is overdue. A job that is created or changed inside the window is announced with a PostgreSQL
notification. The wheel holds copies: when anything is in doubt the timers are dropped and read again.

The wheel is written by hand because it is the heart of the problem, and small. Inserting and cancelling touch a constant number of fields. A bit mask per level finds the
next busy slot with one instruction. The measured cost per timer, next to a heap and the JDK's own scheduled executor, is in
[14 Capacity and performance](../14-capacity-and-performance.md#the-wheel-by-itself).

## Consequences

- Lateness is a matter of milliseconds and does not depend on a polling interval.
- A lost notification makes a job created inside the window at most one load interval plus two seconds late (12 s). It is never lost.
- The window could be hours: the levels reach 47 hours. Sixty seconds is enough to survive a slow database moment and small enough to reload in one query after a change of owner.
- The wheel has one owner thread. Everything else talks to it through a queue of commands, so it needs no lock.

## When to choose differently

With a few hundred jobs and minutes of tolerance, poll once per second and write no wheel at all. When the timers *are* the data and may die with the process, such as request
time-outs inside one server, use the wheel alone without a database.
