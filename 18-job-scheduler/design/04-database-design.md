# 04 Database design

PostgreSQL 18. The full definition is `services/scheduler-service/src/main/resources/db/migration/V1__scheduler.sql`.

```mermaid
erDiagram
  job ||--|{ job_task : "has"
  job ||--o{ job_run : "fires"
  job_run ||--|{ task_run : "consists of"
  task_run ||--o{ task_attempt : "was tried"
  job { uuid id PK
    text tenant_name UK
    smallint shard
    text cron
    timestamptz next_fire_at }
  job_task { text task_key PK
    text handler
    text_array depends_on }
  job_run { uuid id PK
    text trigger_key UK
    timestamptz scheduled_for
    text state }
  task_run { uuid id PK
    text state
    smallint waiting_on
    timestamptz available_at
    bigint fencing_token
    timestamptz lease_until }
  task_attempt { bigint fencing_token PK
    text worker_id
    text outcome }
  shard_lease { smallint shard PK
    text owner
    bigint epoch }
  scheduler_node { text node_id PK
    timestamptz alive_until }
```

## Every index has one question

| Index | Question | Why it stays small |
|---|---|---|
| `job_due (shard, next_fire_at) WHERE ACTIVE` | Which jobs of my shards are due in the next minute? | paused and finished jobs are not in it |
| `job_run (job_id, trigger_key)` unique | Has this fire time been fired? | |
| `job_run_active (job_id) WHERE ACTIVE` | Is the run before still going? | only open runs |
| `job_run_finished (finished_at)` | What is old enough to delete? | |
| `task_run_ready (priority, available_at) WHERE READY` | What should the next worker get? | only waiting tasks, never the history |
| `task_run_running (id) WHERE RUNNING` | Whose lease has run out? | only running tasks |

The last one looks odd, because the question is about `lease_until`. With that column in the index, every heartbeat would write to the index. Without it, a heartbeat is an update inside one page (PostgreSQL calls it heap-only). The reaper reads all running tasks once a second instead, and there are only as many as there are worker slots.

## Locks, and the order they are taken in

| Action | Locks | Waits for |
|---|---|---|
| Fire | shard leases of this node (shared), job rows in order of id | an edit of the same job |
| Take a shard | that lease row; skips locked ones | firing transactions of the old owner |
| Claim | task rows; skips locked ones | nobody |
| Heartbeat | task rows | the end of the same task |
| End, cancel, retry, reap | **run row first**, then task rows | other ends in the same run |

A deadlock needs a circle of waiting. Ending always starts with the run, firing never touches old tasks, and claiming never waits. So there is no circle. `QueueIT.everythingAtOnceEndsCleanly` tries to find one.

## Choices in the columns

- **Identifiers are UUID version 7.** They begin with the time, so new rows go to the right-hand edge of the index. Random identifiers would touch a different page for almost every insert.
- **`trigger_key`** is `time:2027-01-01T09:00:00Z` for a planned run and `request:<key>` for a requested one. One unique key protects both.
- **States are text with a check**, not an enum type. A new state is then an ordinary migration.
- **`depends_on` is an array.** The children of a task are found by reading at most 50 rows of one run. A separate table of edges would be tidier and would add rows to every run.
- **`task_attempt` is written when an attempt ends.** A claim is hot, so it updates one row and inserts none. The running attempt is visible in `task_run`.

## Growth and cleaning

A finished one-task run leaves three rows, 1.1 kB with indexes, measured. The reaper loop deletes runs older than seven days, 500 at a time and once a second, which is up to 43 million a day and node. Above some tens of millions of runs per day, partition `job_run`, `task_run` and `task_attempt` by day and drop whole partitions instead: dropping leaves nothing for vacuum to do.
The price is that the unique key must then contain the partition column, so `scheduled_for` has to join it.

## Durability

`synchronous_commit` stays on. Turning it off would make claims faster, but after a crash of the database the last claims would be forgotten while their workers go on, and the sequence for tokens could give a number twice. A fencing token that is not unique protects nothing.
