# Specification

## The problem

Companies have work that must happen at a time and not because a person clicked: the invoice run at two in the morning, a reminder in ten minutes, the clean-up every hour, a chain of steps that builds a report. One
computer with `cron` does this until that computer breaks, or until the work no longer fits on it.

This system is a **distributed job scheduler**: a service that remembers what should run and when, starts it on time, hands it to one of many workers, and does not lose it when a machine dies in the middle.

## Words

| Word | Meaning |
|---|---|
| **Job** | the definition: a name, a schedule, one or more tasks |
| **Fire time** | a moment at which the schedule says "now" |
| **Run** | one firing of a job, with a planned time |
| **Task** | one piece of work inside a run; may wait for other tasks |
| **Attempt** | one try to do a task |
| **Handler** | the code in a worker that does a task, known to the scheduler only by name |
| **Lease** | the right to work on something until a certain time; it ends by itself |
| **Fencing token** | a number that grows with every claim, so that an old attempt can be recognised |
| **Shard** | one sixty-fourth of all jobs; always owned by at most one scheduler node |
| **Misfire** | a fire time that passed while nobody could fire it |

## What it does

1. **Schedules.** A cron expression with a time zone, with seconds if wanted; one moment (`runAt`); or only on request.
2. **Definitions are repeatable.** `PUT /v1/jobs/{name}` creates or replaces. Sending it twice changes nothing.
3. **Graphs.** Up to 50 tasks per job, each with the tasks it waits for. Cycles are refused.
4. **Retries.** Attempts, exponential backoff with jitter, and a time limit, per task.
5. **Misfire policies.** Run once, run all, or skip, per job, with a grace time.
6. **Overlap.** A job may forbid a new run while the one before is active.
7. **Spread.** A job may start anywhere inside a window after its fire time, always at the same place, so that midnight is not a wall.
8. **Priorities** from 0 (first) to 9.
9. **By hand.** Run now, pause, resume, cancel a run, retry a failed run from where it broke.
10. **Workers** in any language: claim, heartbeat, end, over HTTP.
11. **A view inside.** A dashboard with the wheel, the shards and the jobs; history with every attempt; metrics.

## What it promises

| Promise | How it is kept | Where it is tested |
|---|---|---|
| A fire time gives at most one run | lease with epoch, row lock, unique key | `FiringIT`: twelve threads fire the same 200 jobs |
| A fired run is never lost | job, run and tasks change in one transaction | `FiringIT`, `NodesIT` |
| A task runs **at least** once, or ends as `FAILED` with a reason | leases, attempts | `QueueIT` |
| An old attempt cannot change the state of a task | fencing token | `QueueIT`, smoke test with a frozen container |
| A child starts after all its parents, once | counter under the lock of the run | `QueueIT`: 40 races |
| Never more than 50 ms early | database clock, measured distance | `NodesIT`, also with clocks ten minutes wrong |

It does **not** promise that a task has its effect exactly once in another system. Nobody can promise that alone. It gives the other system the two numbers it needs to protect itself; see [ADR 0004](adr/0004-at-least-once-with-fencing-tokens.md).

## Quality goals

| Goal | Target |
|---|---|
| From planned time to run, in normal operation | 99 % within 100 ms |
| The same while a node has just died | within 15 s, for the shards of that node only |
| A dead worker's task starts again | within 16 s plus the backoff |
| Jobs defined | 10 million |
| Task executions | 100 million a day |
| Availability of firing | 99.95 % a month; the database is the limit |

The first three are checked on this computer. The last three are designed for with the arithmetic in [14](14-capacity-and-performance.md), and not measured.

## Limits

| What | Limit | Why |
|---|---|---|
| Payload of a task | 8 KiB | a queue row must stay small; large data belongs in object storage |
| Request body | 256 KiB | |
| Tasks in a job | 50 | the run is locked while a task ends |
| Jobs of a tenant | 10,000, configurable | one tenant must not fill the wheel |
| Time limit of a task | 24 hours | |
| History | 7 days, configurable | |

## Left out, on purpose

Loops and conditions in graphs, passing data between tasks, running foreign code in isolation, calendars of public holidays, a user interface for editing jobs, and fairness between tenants beyond priorities. The last one is a real weakness: a
tenant with a flood of urgent tasks delays the others. [16](16-interview-guide.md) says how one would add it.

## Components

```mermaid
flowchart LR
  O[Job owners] -->|define, run now| S1
  subgraph nodes [Scheduler nodes, all equal]
    S1[scheduler-1<br/>shards 0-31<br/>timing wheel]
    S2[scheduler-2<br/>shards 32-63<br/>timing wheel]
  end
  S1 --> P[(PostgreSQL<br/>jobs, runs, tasks, leases)]
  S2 --> P
  W1[Workers] -->|claim, heartbeat, end| S1
  W1 --> S2
  W1 -->|effect with token| T[Target systems]
```
