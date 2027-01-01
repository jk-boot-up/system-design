# Specification

A service that answers one question for many programs on many machines: **who may do this now?** It hands out named locks, takes them back from
clients that disappear, and gives every holder a number that protects the data even when the lock alone cannot.

## 1. Who needs it

| Client | Lock | What goes wrong without it |
|---|---|---|
| A nightly invoice run, started on three machines for safety | `billing/invoices` | Customers get two invoices |
| A stock correction that reads, computes and writes | `stock/lamp` | One of two corrections disappears |
| A service of which exactly one copy must be in charge | `search/indexer/leader` | Two copies write over each other |
| A deployment that must not run twice at once | `deploy/shop` | Half of each version is installed |

These are *coarse* locks, held for seconds to hours. A lock that is held for microseconds inside one program does not belong here.

## 2. What it does

| Function | Detail |
|---|---|
| Open a session | The client chooses an unguessable id, a name for people to read, and a lease of 2 to 60 seconds |
| Renew a session | One renewal covers all locks of the session |
| Take a lock | At once or not at all, or wait up to 60 seconds in a first-come queue |
| Fencing token | Every grant carries a number larger than every earlier one |
| Release | With the token, so that a repeated release cannot free a later hold |
| End of a lease | The locks go to the next in the queue, without anybody's help |
| Look | Up to date (from the leader), or possibly a moment old (from any node) |
| Watch | A stream of events for all locks with a prefix, from any node, continued after an interruption |

**Left out on purpose:** shared (reader) locks, re-entrant locks, changing the members while running, data next to the lock, and deadlock detection.
[The interview guide](16-interview-guide.md) says how the first and third would be added.

## 3. What it promises

1. **One holder.** The lock table never has two holders for one lock, whichever nodes crash and whatever the network does.
2. **The holder knows in time.** A client that follows the lease rule stops believing before the service gives the lock away, provided that both
   clocks run at nearly the same speed.
3. **Tokens only grow**, over releases, crashes, restarts and changes of leader.
4. **What was answered stays.** A granted lock survives the loss of any two of five nodes, and a power cut of all five.
5. **No guessing.** Without a majority nothing is changed or confirmed; the answer is `outcome-unknown` or `not-leader`.
6. **Repeating is safe.** Every request may be sent again; the answer is the same and nothing happens twice.

**What it cannot promise:** that a holder that was frozen will not write late. Nobody outside the store can. That is what tokens are for, and the
store must compare them ([decision 0002](adr/0002-one-counter-for-all-tokens.md)).

## 4. How well

| Property | Target | Where it is checked |
|---|---|---|
| Nodes that may fail | 2 of 5 | [failure tests](14-capacity-and-performance.md) |
| Change of leader | under 4 s, at most two election timeouts | `run.sh load`, last part |
| Take and release, 16 clients | p99 under 50 ms on this computer | load test |
| Changes | at least 1,000 a second on this computer | load test |
| Memory | under 192 MB per node | `mem_limit` in compose |

## 5. The picture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--the-picture.dark.svg">
  <img alt="The picture diagram" src="diagrams/spec--the-picture.light.svg">
</picture>

The lock service and the store never talk to each other. The token travels with the client.

## 6. The rules of the lock table

| Situation | Answer |
|---|---|
| The lock is free | granted, next token |
| Held by another session, the client does not want to wait | `lock-busy`, with the name of the holder |
| Held by another session, the client waits | a place in the queue; granted later, or `wait-timed-out` |
| The same request number again | the same answer as before, with the same token |
| A request number that is not larger than an earlier one, and does not fit a present hold | `old-request`; nothing changes |
| The session already holds it or waits for it | `already-held` |
| The session is unknown or its lease is over | `session-gone` |
| Release with a token that is not the present one | `released: false`; nothing changes |

## 7. Limits

100,000 sessions; 1,000 locks per session; 10,000 waiters per lock; names up to 200 characters. They are constants in the code. If two nodes had
different limits they would answer the same command differently, and their tables would drift apart.

## 8. Words

| Word | Meaning here |
|---|---|
| **Raft** | A method by which several machines agree on one list of commands, the *log* |
| **Term** | The number of a leader's time in office. It only grows; each term has at most one leader |
| **Committed** | On the disks of a majority, and therefore final |
| **Lease** | A promise with an end: "this is yours until then, unless you renew" |
| **Fencing token** | The number that comes with a lock and that the store compares |
| **Linearizable** | As if there were one machine that does one thing after the other |
