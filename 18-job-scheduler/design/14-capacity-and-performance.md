# 14 Capacity and performance

## The arithmetic

Assumptions: 10 million jobs, 100 million executions a day, one task per run on average, 5 seconds of work per task, half of all work at round times.

**Rates.** 100,000,000 ÷ 86,400 s = 1157 executions per second on average. If the peak at full hours is ten times the average: about 12,000 per second.

**Database writes.** Firing is done in batches; claiming takes several tasks per statement; ends come one by one.

| Step | Rows written per execution | Transactions per execution | At 1157 per second |
|---|---|---|---|
| Fire, in batches of 100 | 3 (run, task, job) | 0.01 | 12 transactions/s |
| Claim, 10 at a time | 1 | 0.1 | 116 |
| End | 3 (attempt, task, run) | 1 | 1157 |
| Heartbeats, every 5 s for 5 s of work | about 1 | far below 0.1 | small |
| **Sum** | **about 8** | **about 1.1** | **about 1,290 transactions/s, 9,300 rows/s** |

So ends decide. A server with fast disks makes several thousand small commits per second. The average fits on one primary; the peak of 12,000 does not.

**Storage.** A finished run with one task takes 1.1 kB with indexes, measured on fresh tables (1.3 kB when deleted rows have left holes). 100 million a day are 110 GB, and seven days 770 GB. A job takes about 0.6 kB: 10 million are 6 GB. History needs a hundred times more room than the jobs, so the length of the history is the setting that costs money.

**Memory of the nodes.** 60 seconds of window × 1157 = 69,420 timers in all nodes together. An entry with its identifier, times, list links and hash map slot takes about 250 bytes, so 17 MB. The wheel is never the limit.

**Bandwidth.** A claim answer has about 500 bytes per task and an end 200. 1157 × 700 B = 0.8 MB/s. Not a concern.

**Workers.** 1157 per second × 5 s of work = 5785 tasks at the same time. With 64 slots each: 91 workers on average. At a peak of ten times that, either 900 workers or a queue that empties over some minutes. Most owners prefer the queue once they see the price.

**Nodes.** Three, for failure. Four on a day with 100 million.

## Measured on this computer

Apple M2 with 8 cores and 8 GB; Docker has 4 cores and 3.8 GB, shared by all parts. Commands, raw output and method are in [results.md](../tests/performance/results.md).

| Load | Result |
|---|---|
| 5000 jobs due at one instant, planned to fired | p50 345 ms, p95 1361 ms, p99 1448 ms |
| the same, planned to finished | p50 6.6 s, p99 10.5 s; **477 tasks per second** |
| 200 jobs on every second (204 runs per second), planned to fired | p50 27 ms, p95 62 ms, p99 86 ms |
| the same, planned to finished | p50 162 ms, p95 330 ms, p99 479 ms |
| Creating jobs over HTTP | 339 per second, p50 60 ms, p99 592 ms |

So the goal "99 % within 100 ms" holds for a steady load and **not** for a burst of 5000: there the last job fires after 1.45 s. Two nodes with two fire threads each work through batches of up to 500.

Where does a lateness of 27 ms come from, when a tick has 10? A fire time waits up to 10 ms for its tick, the loop sleeps 10 ms *between* turns and not in step with a clock, and the run is stamped while the transaction inserts it, after the locks and the planner.

## The wheel by itself

`./run.sh bench`: one thread, deadlines spread over 60 seconds, best of five rounds, tick of 10 ms.

| Timers | | Insert | Cancel | Expire |
|---|---|---|---|---|
| 10,000 | timing wheel | 60 ns | 81 ns | 740 ns |
| | binary heap | 92 ns | search | 198 ns |
| 1,000,000 | timing wheel | 157 ns | 20 ns | 184 ns |
| | binary heap | 123 ns | search | 1037 ns |

This is a more honest picture than "the wheel is faster". **With few timers the heap wins at expiry**: the wheel turns 6001 times for 5000 timers, and most of its work is turning. **Inserting is equal**: a timer with a random time rarely climbs far in a heap. The wheel wins where many timers wait, by a factor of five at a million, and above all when timers are cancelled, which a plain heap cannot do without looking through everything.

For this system either would do: 70,000 timers and 1157 per second are a small load for both. The wheel was chosen for cancelling and because its cost does not change with the number of jobs.

## Where it gives way first

In the burst the firing was finished after 1.45 s and the tasks after 10.5 s. The time goes into claims and ends. Every end is a transaction of its own that locks the run, reads, and writes three rows.

Two limits lie close together here. All containers together used about 3.6 of the 4 cores. And of ten busy database sessions, nine were waiting to write the write-ahead log. With `synchronous_commit` off, as an experiment, the same burst reached 619 per second against 436 just before. We keep it on; [04](04-database-design.md#durability) says why.

On a real installation the schedulers, the workers and the database have machines of their own. Then the log of the one primary is the limit. What helps, in this order: ends in batches, so that one commit carries many; a faster disk for the log; cells.

## At ten times and a hundred times

| | 100 million a day (this design) | 1 billion a day | 10 billion a day |
|---|---|---|---|
| Executions per second, average | 1,157 | 11,574 | 115,741 |
| Database | one primary, partitions by day | 10 cells, each with its own | 100 cells |
| Ends | one by one | in batches of 50: 231 commits per second instead of 11,574 | the same |
| Storage of 7 days | 770 GB | ten times that | keep 1 day hot, the rest in object storage |
| Schedulers | 4 | 40 | 400 |
| New trouble | full hours | moving a tenant between cells | operating 100 databases |

A **cell** is a complete copy of this system for some tenants. A small directory maps tenants to cells. It is preferred over a distributed database for three reasons: every transaction here touches one job, so nothing needs to cross cells; a broken cell hurts only its tenants; and the largest size that has to be tested is the size of one cell.

Batched ends and the directory of cells are **not** implemented. The order in which to do things: spread full hours (exists, costs nothing), batch the ends, partition by day, and only then cells.
