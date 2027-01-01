# Capacity and performance

## From users to load

Assumptions, all round: 1 billion users a month, a third of them on one day, each asks for 1.5 routes; 20 million cars drive with the app at the peak.

| Step | Arithmetic | Result |
|---|---|---|
| Routes per day | 1,000,000,000 ÷ 3 × 1.5 | 500 million |
| Routes per second, mean | 500,000,000 ÷ 86,400 | 5,800 |
| Routes per second, peak | 5,800 × 3.5 | about 20,000 |
| Positions per second | 20,000,000 cars ÷ 2 s | 10 million |
| Position requests, five in one batch | 10,000,000 ÷ 5 | 2 million per second |
| Written to the log | 10,000,000 × 16 bytes, plus 9 per batch | 180 MB/s, with three copies 530 MB/s |
| Kept for one hour | 178 MB/s × 3,600 × 3 | 1.9 TB |
| Tiles, 30 per session, one session per day for a third of the users | 333,000,000 × 30 ÷ 86,400 | 116,000 per second, most of them answered by the delivery network |

What stands out: positions are five hundred times more numerous than routes. Routes are few and need computing; positions are many and small. That is the reason for separate roles.

## Memory of a map

| Part | Per unit | This city | A country with 20 million junctions, by the same ratio |
|---|---|---|---|
| Roads | 29 bytes | 126,124 → 3.7 MB | 65 million → 1.9 GB |
| Arcs, with one snapshot | 24 bytes | {{CC_ARCS}} → {{MB_ALL}} MB | about 10 per junction in real road networks → 5 GB |
| Usual speeds | 168 bytes per road | 21 MB | 11 GB, better grouped into typical curves |

The third line grows fastest. Many roads share the same shape of a day; a few hundred typical curves and one byte per road replace 168 bytes.

## Measured on this computer

From [the results](../tests/performance/results.md): searches on one thread, random trips on free roads.

| Method | Junctions | Mean | Middle | 99 % within |
|---|---|---|---|---|
{{BENCHROWS}}

New weights: {{CC_NEW}} ms for {{CC_ARCS}} arcs. Preparing the shape: {{CC_BUILD}} ms. A renewal every five seconds therefore keeps {{SHARE}} % of one core busy.

The stack, two nodes with two processors each:

```
{{LOADTABLE}}
```

{{LOADTEXT}}

## The bottleneck

The search is not the largest part of a request. A long route has some hundred points on its line and a page of directions; writing that as JSON and sending it costs more processor time than finding the way. Three steps follow if more is needed, in
this order: send the line in a packed form (about a tenth of the size), leave out alternatives unless they are asked for, then add nodes.

In the traffic role, the bottleneck is the matcher. Each position starts up to eight small searches. It runs in one thread per node here, so one node uses one core for it.

## Nodes for the peak

Take {{NODE_RPS}} routes per second for a node with two processors, as shown above without exhausting it. Then 20,000 ÷ {{NODE_RPS}} = {{NODES}} nodes, and twice as many to survive the loss of a zone with a quiet mind. With maps of countries instead of a city, each search costs more
and each node holds only some regions; plan for a multiple of that.

## At ten times

- Routes: more equal nodes. Nothing else changes.
- Positions: partitions from 4 to 40 and as many matchers. The number of regions rises from 8 to 64, which is one constant and a new edition.
- Closures: every node polls PostgreSQL every two seconds. At 500 nodes that is 250 small queries a second. It still works, but the log would be the better way.

## At a hundred times

- One renewal of all weights no longer fits into five seconds. The 155,087-junction city already took {{CC_NEW400}} ms on one thread. Regions are then renewed in parallel, and only those with news.
- The map leaves the single node. Groups of nodes hold regions, and a small graph of borders lies on all of them.
- Usual speeds become curves shared by many roads.
- Tiles come from files in an object store that a batch job writes. The nodes make only the traffic layer.
