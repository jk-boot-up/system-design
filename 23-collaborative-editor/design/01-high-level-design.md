# High-level design

## The parts

| Part | What it does | What it does not do |
|---|---|---|
| The page (`static/`) | Holds a replica, shows typing at once, keeps unsent edits, undoes | Decide who may do what |
| `editor-service` | Checks rights and edits, puts updates in one order, tells everybody, writes snapshots | Keep anything that cannot be read again from the database |
| PostgreSQL | The log, the snapshots, roles, sites | Take part in merging |
| Redis | Tells other servers "there is something new" and passes cursors on | Store anything |

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--the-parts.dark.svg">
  <img alt="The parts diagram" src="diagrams/high-level-design--the-parts.light.svg">
</picture>

## How an edit travels

1. The text box changes. The page finds out what changed, turns positions into names, applies the edit to its own tree and shows it. All of this is local.
2. If no update is on its way, the edit is sent. Otherwise it waits and travels with whatever else is typed until the receipt comes. A slow line makes larger updates, not more of them.
3. The session of the document takes all updates that wait in its inbox, up to 64, into one transaction. It locks the document's row, reads what other servers have stored meanwhile, checks the updates against its replica and appends the new ones.
4. After the commit it applies them to its replica and tells its clients. The author gets a receipt instead of the text.
5. It publishes the new head number. Another server that has the document open reads the missing updates from the log and tells its own clients.

## Three decisions that carry the design

**The merge needs no order, and the log has one all the same.** A conflict-free replicated data type (CRDT) would converge with any order of delivery. But "what have I missed?" is a hard question for a set and a trivial one for a list. One number per document makes catching up, cutting the log and finding gaps simple. The price is a row lock per document, held for one short transaction. See [ADR 0003](adr/0003-one-log-order-per-document.md).

**Any server serves any document.** There is no owner to elect, no routing by document and no hand-over when a server dies. Two servers with the same document open meet in the database. See [ADR 0006](adr/0006-any-server-serves-any-document.md).

**The database is the only truth.** Sessions, replicas, cursors and queues can all vanish. A server that starts knows nothing and needs nothing.

## Why the pieces fail well

A client keeps an edit until it has a receipt, and an edit has a counter. Everything else follows. If anything between key press and receipt breaks, the client sends the edit again, and the server either stores it or says "I have that". There is no state in which somebody must decide whether it happened.

The opposite direction is just as simple: a client that says "I have read up to 812" gets 813 and onwards, from any server. If the log does not reach back that far, it gets the whole document and puts its unsent edits on top.

## What grows with what

Work per edit is a transaction shared by a batch, plus one message for each reader. Memory is one replica for each open document on each server that has it open. The narrow place is a single very popular document: all of its updates go through one row lock, and every update goes to every reader. [Capacity and performance](14-capacity-and-performance.md) has the numbers and what to change at ten and a hundred times the load.
