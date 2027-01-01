# 0002 A store of our own instead of SQL tables

## Context

The load is one-sided: 66 667 small writes a second that never change, all of them "now", and few reads that take long stretches of few series. Could a database that everybody knows do this?

## Options

| Option | What it gives | What it costs |
|---|---|---|
| PostgreSQL, one row a sample | joins, SQL, backups, people who know it | measured by `PostgresYardstickIT`: **@PGB@ bytes a sample** with its primary key; deleting old rows is work of its own |
| PostgreSQL with a time-series extension | SQL and compression | the extension decides what is possible; still one server for writes |
| Wide-column store (Cassandra, HBase) | writes scale out | a cluster to run; compression is general, not made for time and value; the label index has to be built on top anyway |
| Own store: memory head, log, compressed blocks | **@OURB@ bytes a sample** in the same test, @RATIO@ times less; deleting a day is deleting a folder | about 1 500 lines that must be right; no transactions, no updates, no joins |

## Decision

Our own store (`storage`, `chunk`, `index`, `wal`), because three properties of the data can be used that a general database must not assume:

1. Samples arrive in time order, so a series is an append to one open chunk and never an insert in the middle.
2. Neighbours in time are alike, so the difference to the previous sample takes a few bits (decision 0003).
3. Nothing is updated and everything expires by age, so files are immutable and are deleted as a whole.

The same test runs the same question against both and compares the sums, so the small size is not bought with a wrong answer.

## Consequences

- We own the crash safety. It is tested by cutting the log at every byte, by putting files back as they were in the middle of a step, and by killing the process in the smoke test.
- A sample can be neither corrected nor deleted singly. That is right for observations and wrong for orders.
- Samples for a time that is already in a block are refused (`OUT_OF_BOUNDS`).

## When to choose differently

In real work, take Prometheus, VictoriaMetrics or a hosted service, which have years of use behind them; this store exists to show how they work. Take PostgreSQL when there are a few hundred series, or when each value must be joined with business data.
