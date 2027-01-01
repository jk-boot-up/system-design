# 0003. Each document has one ordered log

## Context

The merge gives the same text for any order. Yet servers and clients must find out what they have missed, the log must be cut at some point, and an edit that was sent twice must be stored once.

## Options

| Option | For | What it costs |
|---|---|---|
| No order; compare "what have you seen from each site" | Works without any central place, even between browsers | Everybody sends a list with one entry for each site ever used; cutting needs agreement |
| Number from a database sequence | No lock | 813 can become visible before 812; readers skip updates for ever |
| Number from the document's row, locked until the commit | Order is the order of commits; one number says everything | Transactions for the same document wait for each other |
| Kafka, one partition for each group of documents | High throughput, order for free | Checking against the current text must happen before or after the log; one more system; a partition is shared by many documents |

## Decision

The row of the document gives the number. The transaction locks it, reads what other servers stored, checks, appends, commits.

## Consequences

- "I have read up to 812" is the whole protocol for coming back.
- Under the lock a server's replica is exactly the head of the log. So the counter check for repeated edits and the check for unknown letters are exact, with no window between check and append.
- Commits for one document happen one after another. Updates that arrive meanwhile share the next transaction, up to 64. In the load test with @@HOTPENS@@ writers on one document the average was @@HOTBATCH@@ updates for each transaction.
- Different documents never wait for each other.

## When to choose differently

If clients talk to each other without a server, there is no place that could give numbers, and lists of sites are the price. If one document must take thousands of transactions a second, give it an owner that keeps the order in memory (see [0006](0006-any-server-serves-any-document.md)).
