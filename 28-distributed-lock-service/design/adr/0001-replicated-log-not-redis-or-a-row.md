# 0001 Keep the locks in a Raft log, not in one Redis or one database row

## Context

A lock service is asked one question, "who may do this now?", and a wrong answer damages somebody else's data. It must therefore give the same
answer after a crash of any one machine, and it must hand out a number that grows with every holder (see [0002](0002-one-counter-for-all-tokens.md)).
It is also small: a few thousand changes a second and a few megabytes of state. So correctness decides, and speed only has to be sufficient.

## Options

| Option | What it gives | What it costs | Measured here, 16 clients on their own locks |
|---|---|---|---|
| A key with an expiry in one Redis | Very little to run; fastest | The lock is gone after a restart without persistence, or after a failover to a replica that had not received the key. No token that grows | 67,540 a second, p99 4.8 ms |
| The same key in several independent Redis servers, majority wins | Survives the loss of one server | Correct only while clocks and pauses behave; still no token | not built |
| A row in PostgreSQL with holder, end of lease and counter | Durable, has a token, often already there | One primary: a failover takes the locks down with it, and a replica that lags may forget one. No queue, clients poll. Rows must be kept for ever | 22,717 a second, p99 4.4 ms |
| A finished product with a replicated log | Years of use | A black box in a repository that is meant to explain it | not built |
| **A replicated log written here** | Survives two of five machines, has tokens, queues and watches | Most code, needs the strictest tests ([0008](0008-a-simulator-before-a-cluster.md)) | 2,342 a second, p99 52.0 ms |

## Decision

Five nodes hold the lock table and copy every change through Raft. A change counts when three of them have it on disk.

## Consequences

- Any two machines may fail and no lock is lost or given twice. With three gone, it makes no changes and confirms nothing; it never guesses.
- Every change costs a round trip to the second-fastest follower and a disk write there.
- It is the slowest of the three by far: about a tenth of one PostgreSQL here. For a few thousand changes a second that is enough, and it is the price of surviving two machines.
- There are five machines to care for, for a few megabytes of data. Many teams should share one cluster.

## When to choose differently

- If the lock only saves work, for example so that a report is not computed twice, take the Redis key. A rare double run costs less than five nodes.
- If all protected data lives in one PostgreSQL, take the row, or simply lock the data itself with `select … for update`. No lock service is needed.
- In production and without a reason to build, run a finished product. The value of this code is that it can be read, broken and measured.
