# 0006. No server owns a document; Redis only gives hints

## Context

People who edit the same document are connected to different servers. These must learn of each other's edits quickly, and no edit may be missed.

## Options

| Option | For | What it costs |
|---|---|---|
| One owner server for each document | Order in memory, fewest messages, large batches | Finding the owner, moving it, and making sure that an owner that was only slow is not a second one. Every such design needs leases and fencing |
| Any server; updates travel through Redis | Fast | Redis publish and subscribe loses messages without a word; then a hole must be noticed and filled anyway |
| Any server; Redis says "there is news", the log has the news | One way of reading, and it has no gaps | One read from the database for each server and batch |
| Any server; PostgreSQL `LISTEN` and `NOTIFY` | One system less | Commits that notify wait for each other in the whole database, across all documents; cursors would go through the database too |

## Decision

Any server serves any document. After a commit a server publishes the new head number. Others read the log. Every two seconds each server asks the database for the heads of all its open documents, in one query.

## Consequences

- A dead server needs no reaction. Its clients go elsewhere, and there is nothing to take over.
- Redis can be stopped. Measured in the demo: an edit then reaches the other server after @@REDISDOWN@@ instead of a few milliseconds.
- A document that is open on two servers is in memory twice and costs an extra read for each batch.
- The regular question costs one query every two seconds for each server, whatever the number of documents.

## When to choose differently

When single documents have hundreds of writers, an owner pays off: it can acknowledge from memory after writing to a replicated log and needs no lock. Then take the ownership from a system that is made for it (leases with fencing numbers in etcd or in the database), and keep this design for all the small documents.
