# 0001 A log, not a queue that forgets

## Context

Four groups read every event. Together they receive about four times what comes in. Some are late for hours after a fault of their own, and sometimes a team wants to read last week again, because its program had a mistake. Order
matters per key.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Work queue: the broker tracks each message and deletes it when it is acknowledged | single messages can be repeated, delayed, given to any free worker | state for each message and each reader: at 46,000 messages per second and four groups, 184,000 changes of state per second, all of which must be replicated; nothing can be read again; order is lost as soon as one message is repeated |
| A table in a database, readers mark rows | transactions with the business data | each message is written to journal, table and index, then updated by every reader, then cleaned up |
| **Append-only log with a position per group** | a reader costs one number per partition; reading again is free; order per partition; writing is only appending | a message cannot be acknowledged alone; a slow message holds up its partition; workers are limited by the number of partitions |

## Decision

A log. Per group and partition one position is stored. With 48 partitions, 4 groups and one commit per second that is 192 small messages per second, a thousandth of the work queue's bookkeeping.

## Consequences

- Retention is a rule about time and space, not about who has read what. A group that is late for longer than the retention loses messages; it must watch its lag.
- One message that fails blocks its partition until the consumer puts it aside. The [runbook](../15-runbooks.md) shows how.
- Compaction becomes possible: a log that keeps the newest message per key is a table that can be replayed. The positions of the groups use this themselves.

## When to choose differently

For tasks instead of events: sending mails, converting pictures. There is one reader, order does not matter, the time per task varies from milliseconds to minutes, and single tasks are repeated or delayed. A work queue fits exactly. So does a table with
`FOR UPDATE SKIP LOCKED` when the tasks are few and belong to rows in the same database.
