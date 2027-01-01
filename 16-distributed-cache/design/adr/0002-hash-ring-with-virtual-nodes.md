# 0002 A hash ring with virtual nodes
**Accepted.**

## Context
Every client and every node must know which node owns a key, and give the same answer. When a node joins or dies, as few keys as possible should change their owner: each key that moves is a miss or a transfer. `hash modulo number of nodes` is ruled out by one measurement: going from 10 to 11 nodes moves 90.9 % of the keys, where 9.1 % would do.

`RingBench`, 200,000 keys on 10 nodes:

| Virtual nodes per node | Fullest node, share of the average | Emptiest | Moved when an eleventh node joins | Memory of the ring |
|---|---|---|---|---|
| 1 | 177 % | 8 % | 15.4 % | under 1 kB |
| 10 | 160 % | 63 % | 6.1 % | 1 kB |
| 40 | 145 % | 69 % | 10.6 % | 6 kB |
| **160** | **115 %** | **88 %** | **7.3 %** | **25 kB** |
| 640 | 107 % | 96 % | 8.7 % | 100 kB |

## Options
| Option | What it gives | What it costs |
|---|---|---|
| Ring with virtual nodes (chosen) | The list of names is all that has to be agreed on; the rest is computed | Balance only on average; the fullest node decides when memory runs out |
| Fixed slots (for example 16,384) with a table slot → node | Any slot can be moved by hand; balance can be made exact | The table is data that must be agreed on, stored and repaired; somebody has to decide each move |
| Rendezvous hashing (highest score wins) | Good balance without virtual nodes | One hash per node for each lookup: fine for 10 nodes, a cost for 200 |
| Jump hash | No memory, exact balance | Nodes are numbers and only the last one can leave; a node in the middle that dies does not fit |

## Decision
A ring with 160 points per node. The copy of a key lives on the next point that belongs to a different node.

That choice of the copy is worth more than the balance. Take a dead node off the ring, and each of its keys now belongs to exactly the node that already holds the copy. `HashRingTest` checks this for each of 20,000 keys and each node. A failover is therefore not a move of data at all: only the map changes.

## Consequences
- Capacity must be planned for the fullest node: 15 % above the average (document 14 does).
- With 160 points the heirs of a dead node are all other nodes, not one neighbour that would fall next.
- The hash function is part of the contract between all versions of all clients. A test fixes its values.

## When to choose differently
When single slots must be moved for a reason (one customer on bigger machines, moves under the control of an operator), take slots. When nodes are never removed from the middle, as with numbered shards of a database, jump hash is smaller and exact.
