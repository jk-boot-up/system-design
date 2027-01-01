# ADR 0001: A small worker of our own instead of Flink or Kafka Streams

## Context

The stream program needs windows in event time, watermarks, state that survives a crash, and exactly-once results in PostgreSQL. Two good frameworks offer all of this. The stack has to fit into 2.2 GB of memory, and the reader wants to see how it works.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Apache Flink | watermarks over all partitions, large state, checkpoints, a two-phase commit into a database | a job manager and at least one task manager: about 1.5 GB before the first click. Results appear at the end of a checkpoint, or need idempotent writes |
| Kafka Streams | a library, no cluster; state in RocksDB with a copy in Kafka; transactions inside Kafka | exactly-once ends at the edge of Kafka, so the way into PostgreSQL still needs care. Window time moves only with records of the same partition: a quiet one never closes. Three more topics |
| Own worker | about 310 lines around the Kafka consumer; every step can be read and broken; 288 MB | we own the hard parts: rebalancing, fencing, rebuilding, quiet partitions. No joins, no large state |

## Decision

An own worker. The state is small and has a shape that makes it possible: counts are sums and can live in the database, and the memory of the rules covers only the last 16 minutes and can be read again from the log. So neither a state store nor a checkpoint format is needed.

The core is separate from Kafka and from the database. It could be moved into a Flink function as it is.

## Consequences

- Recovery is one path: forget everything, claim the partition, read again. It is used after every kind of problem and therefore well tested.
- Each new feature that needs large state (a join with impressions, windows of a day per device) would be hard to add.
- We depend on the behaviour of the Kafka consumer in a rebalance. `WorkerIT` covers a worker that leaves, one that dies and one that comes back.

## When to choose differently

Take **Flink** when state no longer fits into memory (for example, joining each click with its impression over a day), when there are many such jobs, or when a team already runs it. For a company with a billion clicks a day that is likely. Take **Kafka Streams** when the results stay in Kafka or when a
service needs a few aggregations without a database. In an interview, name one of them as the default and then explain what it does for you; this folder is that explanation.
