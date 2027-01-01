# 0008. Spring with virtual threads, one thread for each open document

## Context

A server holds thousands of connections, most of them silent, and hundreds of open documents. The document structure is a mutable tree. Database calls block.

## Options

| Option | For | What it costs |
|---|---|---|
| Netty, everything on event loops, a non-blocking database driver | Least memory for each connection | All code in callbacks; one blocking call stops many documents |
| A lock around each document, called from connection threads | Few lines | Every connection waits while a transaction runs; nothing gathers batches |
| Spring MVC on Tomcat, a virtual thread for each document with an inbox | Plain blocking code; order is obvious; waiting updates form a batch by themselves | A queue between network and document that needs a limit |
| An actor library | Supervision, distribution | A large dependency for one queue and one loop |

## Decision

The third. One virtual thread for each open document takes everything from an inbox: edits, joins, cursors, news from other servers. Another virtual thread for each connection writes to the socket from a bounded queue.

## Consequences

- `SequenceDoc` needs no locks, and tests can call one turn of the loop directly. That is how a failure is placed exactly between commit and answer.
- While a transaction runs, new edits gather in the inbox and share the next one. The system gets more efficient under load.
- A slow reader fills only its own queue. At 1,000 messages or 4 million characters it is cut off and catches up from its number.
- A document whose transaction hangs stops alone. Statements end after 5 seconds.
- Tomcat keeps buffers for each connection. Measured: about 150 KB each, so a server with 768 MB takes 1,500 and refuses the next. For 100,000 connections on one machine Netty would be the better ground.

## When to choose differently

If the server only passes messages on and never touches a database, event loops are simpler and leaner. If documents have an owner, the same loop can keep the order in memory, and only its last step changes.
