# Load test results

**Machine:** Apple M2, 8 cores, 8 GB of memory. Docker's virtual machine has 4 cores and 3.8 GB. Everything ran on it together: PostgreSQL, two schedulers, two workers, the target, and the load generator outside. Other projects were being built on the same computer, so the numbers are careful ones, not best ones.
**Date:** 1 January 2027. **Stack:** `deploy/compose/compose.yaml` as it is, 1.4 GB of limits.

## The whole system

`./run.sh up`, then `./run.sh load`. All times come from the database clock: planned time, firing transaction, claim, end.

**Creating jobs.** 5000 `PUT` requests, 32 at a time, over both nodes: 339 per second, p50 59.8 ms, p95 286 ms, p99 592 ms, no errors.

**5000 jobs due at the same instant.** One empty task each, two workers with 32 slots.

| | p50 | p95 | p99 | max |
|---|---|---|---|---|
| planned to fired | 345 ms | 1361 ms | 1448 ms | 1451 ms |
| planned to claimed | 6509 ms | 10134 ms | 10414 ms | 10464 ms |
| planned to finished | 6585 ms | 10187 ms | 10453 ms | 10487 ms |

All were finished after 10.5 s: **477 tasks per second**. Firing alone: 5000 in 1.45 s.

**Steady.** 200 jobs that fire every second, for half a minute: 6329 runs, 204 per second, every one succeeded.

| | p50 | p95 | p99 | max |
|---|---|---|---|---|
| planned to fired | 27 ms | 62 ms | 86 ms | 118 ms |
| planned to claimed | 135 ms | 291 ms | 407 ms | 585 ms |
| planned to finished | 162 ms | 330 ms | 479 ms | 596 ms |

**Size.** A finished run with one task takes 1101 bytes in all tables and indexes, free space included; a job takes 605 bytes.
**Memory** after the load: schedulers 241 and 211 MiB of 320, workers 107 and 101 of 160, PostgreSQL 148 of 320, target 69 of 128.

@DIAG@
## Recovery times, from the smoke test

| What | Seen |
|---|---|
| A cron job on every second, worst lateness | 25 ms |
| 20 jobs due nine seconds after a scheduler was killed, worst lateness | 1.5 s (up to 13 s is possible; it depends on when the lease was renewed last) |

## The timing wheel

`./run.sh bench`: one thread, deadlines at random within 60 s, tick 10 ms, best of five rounds. Nanoseconds per timer.

| Timers | Structure | Insert | Cancel | Expire |
|---|---|---|---|---|
| 10,000 | timing wheel | 60 | 81 | 740 |
| | binary heap | 92 | needs a search | 198 |
| | `ScheduledThreadPoolExecutor` | 742 | 526 | not measured |
| 100,000 | timing wheel | 125 | 36 | 120 |
| | binary heap | 197 | needs a search | 275 |
| | `ScheduledThreadPoolExecutor` | 382 | 201 | not measured |
| 1,000,000 | timing wheel | 157 | 20 | 184 |
| | binary heap | 123 | needs a search | 1037 |

A second run on the same day gave the same picture with differences of up to a factor of two. Differences smaller than that mean nothing here.
