# Database design

One PostgreSQL database holds the state and the queue. The schema is `services/judge-service/src/main/resources/db/migration/V1__judge.sql`.

```mermaid
erDiagram
  problem ||--o{ test_case : has
  blob ||--o{ test_case : "input, expected"
  problem ||--o{ submission : "is solved by"
  contest ||--o{ contest_problem : offers
  problem ||--o{ contest_problem : "appears in"
  contest ||--o{ participant : has
  contest ||--o{ submission : receives
  submission ||--o{ run_task : "is cut into"
  submission ||--o{ test_result : collects
  submission ||--o{ artifact : "compiled to"
  submission ||--o| fingerprint : "is compared by"
  contest ||--o{ scoreboard_cell : shows
```

## The tables that carry the design

**`run_task` is the queue.** One row is work for one runner. `start_tag` is its place in the fair order, `attempt` the fencing number, `lease_until` the time until which the runner is believed to be alive.

```sql
update run_task set state = 'LEASED', attempt = attempt + 1, runner = :runner, lease_until = :until
where id = (select id from run_task where state = 'QUEUED' order by start_tag, id limit 1 for update skip locked)
returning ...
```

`skip locked` lets many runners claim at once: each one steps over rows that another is taking. The index `run_task_next (start_tag, id) where state = 'QUEUED'` holds only what waits, so a claim costs the same after a
year of history as on the first day.

**`fair_flow` and `fair_clock`** hold the virtual time of each person and of the queue. Adding a submission is one statement, which books the cost of all its tasks at once: the upsert on the person's row is the lock, and the returned value minus the cost is the start tag. The test tasks inherit the tag of their compilation. The clock row
is moved on with `skip locked` as well; a claim that finds it busy leaves that step to the next claim instead of waiting.

**`submission.generation`** goes up with every rejudge. Tasks and results carry the generation, so a late answer about the old test data cannot reach the new judgement.

**`scoreboard_cell`** is one person, one problem, one contest, with the real values and the values that the public sees after the freeze. It is always **recomputed from the submissions**, never counted up. That is why a repeated result, a rejudge, or
verdicts that arrive out of order cannot spoil it.

**`blob`** stores test data under its SHA-256. Equal files are stored once, and agents may keep them for ever.

**`artifact`** exists between compiling and the verdict, and is deleted in the transaction that writes the verdict.

## Indexes

| Index | Serves |
|---|---|
| `run_task_next` partial on QUEUED | the claim |
| `run_task_leases` partial on LEASED | the search for silent runners, every second |
| `run_task_finished` partial on DONE | the average task time for the autoscaler |
| `submission_pending` partial | the limit on waiting submissions for each person |
| `submission_of_cell` | rebuilding one cell of a board |
| unique `(user_id, idempotency_key)` | one submission for each key, also when two requests race |

## Transactions and locks

Isolation is READ COMMITTED; safety comes from explicit row locks, always in the order **submission, task, cell**. Two chunks that finish in the same moment queue up on the submission row, and the one that comes last sees the other's results and
decides. A test runs this race again and again. No transaction is open while a program runs.

## Growth and cleaning

A submission is about 2 KB of source, three tasks and ten results: roughly 4 KB with indexes. Finished `run_task` rows are worth nothing after a few days; delete them in batches, or partition the table by month. The queue updates rows
often, so `autovacuum_vacuum_scale_factor` for `run_task` should be low (0.02) once there are millions of them. A backup restores a consistent queue: leases have run out by then and every open task simply runs again.
