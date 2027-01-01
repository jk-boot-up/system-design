# Decision records

Each record answers one "why this and not that?".

| Record | Question |
|---|---|
| [0001](0001-timing-wheel-in-front-of-the-database.md) | Poll the database, or wait in memory? |
| [0002](0002-postgresql-is-the-queue.md) | A broker, or a table? |
| [0003](0003-sharded-leases-and-no-leader.md) | One leader, or shares for all? |
| [0004](0004-at-least-once-with-fencing-tokens.md) | What if the worker is not dead after all? |
| [0005](0005-the-database-clock-decides.md) | Whose clock is right? |
| [0006](0006-own-cron-with-written-rules-for-clock-changes.md) | What is 02:30 on the night the clocks change? |
| [0007](0007-misfires-run-once-by-default.md) | What about the times that were missed? |
| [0008](0008-full-jitter-between-attempts.md) | How long to wait before trying again? |
| [0009](0009-one-model-for-single-tasks-and-graphs.md) | How does a task know that its parents are done? |
| [0010](0010-workers-pull-over-http.md) | Push work, or let workers ask? |
