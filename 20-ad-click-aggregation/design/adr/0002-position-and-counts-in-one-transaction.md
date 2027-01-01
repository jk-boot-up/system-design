# ADR 0002: The position in the log is saved in PostgreSQL, together with the counts

## Context

Kafka delivers a record again if the worker dies before it has saved its position. Counts are sums, so a record that is processed twice is counted twice. With two stores there is always a moment in which one is saved and the other is not.

## Options

| Option | Exact? | What it costs |
|---|---|---|
| Save the position in Kafka after the counts | no: a crash in between counts up to one second of clicks again | nothing. At 10,000 clicks a second, one crash can bill 10,000 clicks twice |
| Save the position before the counts | no: clicks are lost instead | nothing |
| Write each click as a row with a unique id, and count with a query | yes | one row for each click instead of one for each ad, minute and partition: {{ROWFACTOR}} times more rows in the load test |
| Kafka transactions, results into a topic, then into the database | yes inside Kafka; the last step needs one of the other methods anyway | one more topic, results visible only after a commit, two systems to understand |
| Two-phase commit over Kafka and PostgreSQL | yes | prepared transactions that hold locks when a coordinator dies |
| Position in the same transaction as the counts | yes | the position is not where Kafka tools look for it; the target must have transactions |

## Decision

`partition_progress` holds the position for each partition. `CheckpointStore.save` moves it with the condition *epoch is ours and position is where this checkpoint starts*, and adds the counts, in one transaction.

The price of exactness is one more row for each partition and second. A checkpoint took {{CHECKPOINT}} in the load test, and the row update is a small part of that. It is by far the cheapest of the exact options, because no second system takes part.

## Consequences

- An old owner cannot write: its epoch is out of date. This is the fencing that a Kafka group does not give to other stores.
- A commit whose answer was lost can be sent again; the store sees that its work is done.
- A restored backup is consistent in itself. The workers continue from its position and count the rest again.
- The workers also write the position to Kafka, but only so that lag can be shown. Nothing reads it.
- `auto.offset.reset` is `none`: a gap in the log stops the worker and is not jumped over.

## When to choose differently

If the target has no transactions (a column store, a search index, a cache), let each checkpoint write *absolute* values under a key that contains the partition and the window. Repeating a write is then harmless. That needs the full state of open windows in the worker, so the state must be saved: this is the point where Flink pays off.
If the numbers are only for a chart, save the position afterwards and accept a small error after a crash.
