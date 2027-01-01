# 0003 The queue is a table, and its waiting time decides the number of runners

## Context

Submissions come in waves: nearly nothing for hours, then a contest opens. The queue must lose nothing, give work out in a fair order that changes with every arrival, and notice runners that died. A task takes about a second, which is long for a queue.

## Options

| Option | For | Against |
|---|---|---|
| **Table in PostgreSQL with `skip locked`** | Accepting and queueing are one transaction; any order by an index; cancelling is an update | Every claim is a write in the main database; a ceiling of some hundreds or thousands of tasks a second |
| RabbitMQ | Push, acknowledgement, high rate | Order is fixed on arrival; a second system that can disagree with the first; needs an outbox |
| Kafka | Very high rate, replay | One slow task blocks its partition; no fair order; runners limited by partitions |
| Redis sorted set | Fast, any order | Work in memory can be lost; leases have to be built; again two systems |

## Decision

A table. One submission makes about three tasks. Measured here, judge-service and PostgreSQL together accepted **200 submissions and finished 351 tasks (117 whole submissions) a second** with pretended runners, on a computer shared with other work. Two real runners finish 3.7 submissions a second. So the queue could feed a fleet far larger than this computer can hold, and the runners are
the scarce part, not the queue.

Runners wait in a long poll and are woken by `LISTEN` and `NOTIFY`. The number of runners follows from the promise to people: `busy runners + waiting tasks × seconds for a task ÷ 20 seconds`.

## Consequences

- No outbox, no broker to run, and one backup holds everything.
- Rows that change often leave dead versions behind, so `run_task` needs eager cleaning by autovacuum. The partial index keeps claims fast.
- `NOTIFY` takes a database-wide lock at commit. It is the earliest thing to go when the rate rises by a factor of ten or more.
- Processor load is useless for scaling: a runner shows 100 % with one task waiting and with ten thousand.

## When to choose differently

Above a few thousand tasks a second, or when several services need the same events, take a broker for delivery and keep the fair order in front of it: a dispatcher that hands over only as many tasks as there are free runners. Splitting the table by contest goes a long way before that.
