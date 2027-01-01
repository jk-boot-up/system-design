# 0002 The task table is the queue

## Context

A fired task has to reach one of many workers. It then needs a lease, attempts, a next try in 40 seconds, a priority, and a way to be cancelled. All of that is state that changes
while the task waits.

## Options

| Option | Good | Cost |
|---|---|---|
| Kafka | very high throughput, replay | a slow task holds up its partition; no single-message delay, priority or cancel; "fired" and "sent" are two writes |
| RabbitMQ | made for work queues, priorities | delays need a plugin or dead-letter tricks; cancelling a queued message is not possible; again two writes |
| Redis lists or streams | fast | may lose the last second after a crash unless every write is synced; two writes |
| **PostgreSQL table with `FOR UPDATE SKIP LOCKED`** | **one transaction moves the job on, creates the run and enqueues its tasks** | every claim is a row update that vacuum has to clean up; one primary takes all writes |

## Decision

`task_run` is the queue. Claiming is one statement: pick ready rows in order, skip rows that another claim has locked, mark them as running, return them.

What keeps it fast is mostly the index. It is partial (`WHERE state = 'READY'`), so its size follows the waiting tasks and not the history. `lease_until` is in no index, so a heartbeat updates the
row on its own page and touches no index. The table leaves 30 % of each page free for that and is vacuumed after 2 % of changes.

## Consequences

- There is no moment in which a job has fired but its task is not queued, or the other way round. No outbox, no repair job.
- Every question about the queue is a query: what waits, since when, why did it fail.
- The ceiling is one database: see the measured rate in [14](../14-capacity-and-performance.md). Beyond it, tenants are divided over several independent databases ("cells").
- Idle workers would hammer the database with empty claims. They do not: a claim waits inside the scheduler node, and each node asks once per 200 ms for all of them.

## When to choose differently

Above roughly ten thousand short tasks per second, or when many independent consumers need the same event, put a broker behind the scheduler and keep only the schedule in the database. Then
accept an outbox between the two.
