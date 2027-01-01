# 0004: Nodes follow the table by transaction horizon

Status: accepted

## Context

Every places node holds a copy of the index (see [0001](0001-index-in-the-memory-of-each-node.md)). When an owner adds, moves or removes a place, all nodes must learn of it within about a
second, and none may miss it: a missed change stays wrong until the node restarts, and nobody notices.

The usual recipe, "read the rows with a number higher than the last one I saw", has a hole. Numbers are given out when a transaction *starts writing*,
but rows become visible when it *commits*. Transaction 100 (a slow import) and 101 (a click) run together. 101 commits first; the reader sees 101 and
remembers it. Then 100 commits. The reader asks for "higher than 101" for ever and never sees 100. A timestamp column has the same hole.

## Options

| Option | What it costs |
|---|---|
| Highest number or timestamp seen | Loses changes, rarely and silently |
| The same, but read the last minute again each time | Two polls a second repeat a minute of changes 120 times; still loses an import that takes longer than the minute |
| One lock around every write, so that numbers and commits have the same order | Correct; all writers wait for each other, an import blocks every owner |
| `LISTEN/NOTIFY` | Quick, but a node that was disconnected for a moment has lost the messages, so a second way is needed anyway; does not work on replicas |
| Logical decoding, for example Debezium with Kafka | Correct and right for many consumers; a connector, a broker and a schema to operate, for one consumer |
| **Transaction horizon** | One extra column; a long transaction delays all changes behind it |

## Decision

Each row stores the id of the transaction that wrote it last (`changed_by_tx`, set by a trigger, so a person with a SQL prompt cannot forget it). A poll asks
PostgreSQL for `pg_snapshot_xmin`: the oldest transaction that is still running. Everything before it is finished. The node reads the rows in
`[last horizon, new horizon)` and then remembers the new horizon. Rows are never deleted, only marked, because a deleted row could not be read. A trigger refuses
`DELETE`.

At the start a node notes the horizon *before* it loads the table. Changes made during the load are read twice, and putting a point twice is the same as once.

## Consequences

- No change is lost. `PlacesIT.aSlowTransactionIsNotLostByTheHorizonAndIsLostByANaiveCursor` runs both readers side by side.
- It also holds on a streaming replica: `ReplicaIT` shows it with a real one. The feed therefore reads from `DB_READ_URL` in production.
- Freshness is one poll (500 ms) plus the longest running write transaction plus replica lag. An import of ten minutes in one transaction stops the news for ten
  minutes, for everything. Imports must commit in portions; the metric `places.index.age.seconds` does not show this, so the runbook says how to look for it.
- After a restore into a new cluster the transaction ids start again. A node keeps its horizon only in memory and loads everything at its start, so
  restarting the nodes after a restore is enough.

## When to choose differently

With several consumers (search, analytics, partners) the decoding pipeline pays for itself. If writes are rare and short, one advisory lock is the simplest correct
answer. If a change may be seen a day late, rebuild a file each night and skip all of this: many real place directories do exactly that.
