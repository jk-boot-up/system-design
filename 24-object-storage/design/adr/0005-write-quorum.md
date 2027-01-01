# A write is safe with k + 1 shards

Status: accepted

## Context

A stripe has six shards. Waiting for all six means that one slow node slows every write that it takes part in, and that one dead node stops them. With seven nodes,
a coded stripe uses six, so nearly every write would be hit.

## Options

| Confirm after | Losses survived at that moment | Two dead nodes of seven | Risk |
|---|---|---|---|
| 4 of 6 (k) | 0 | writes work | one more failure loses data that was confirmed |
| **5 of 6 (k + 1)** | 1 | writes work | full strength comes some seconds later |
| 6 of 6 | 2 | writes stop | none; but availability is that of the worst node |

## Decision

`BlobWriter` sends all shards at once. A node that refuses is replaced by the next spare. As soon as k + 1 shards are on disk, the ones still missing get a grace of
500 ms. If they do not arrive, the stripe is committed with a 0 in place of their node, and a repair task is inserted **in the same transaction**. With fewer than k + 1 the
write fails with 503, and the old object stays.

Three copies follow the same rule: two of three must be there.

## Consequences

- No write is confirmed that a single failure could destroy.
- Two dead nodes leave reads and writes working. With three dead nodes, coded writes stop; reads of stripes that lost only two shards go on.
- A straggler that arrives after the grace leaves an extra shard that no row points to. The audit deletes it.
- The metric `objects.stripes.incomplete` counts such stripes. If it rises, a node is sick.

## When to choose differently

- **Compliance archives** that must never have a weak minute: require all shards, and accept refused writes.
- **Wide codes such as 10+4:** k + 2 is the better limit, because eleven disks are more likely to include a second failure.
