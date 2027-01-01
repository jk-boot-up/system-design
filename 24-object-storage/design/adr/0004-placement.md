# Placement by rendezvous hashing, written down

Status: accepted

## Context

Each stripe needs six different nodes, not more than two in one zone, chosen evenly by disk size. When a node is added or lost, as little as possible should
move. Every gateway decides on its own.

## Options

| Option | State needed | When a node is added | Zones and weights | Finding a shard |
|---|---|---|---|---|
| `hash mod n` | none | almost everything moves | hard | computed |
| Ring with virtual nodes | the ring, about 100 points per node | 1/n moves | walk on until the rule fits | computed |
| **Rendezvous hashing** | list of nodes | the new node takes only its share | a rule while going down the ranking; weight in the score | computed, or recorded |
| A central service chooses | its own database | nothing moves | any rule | must be recorded |

And separately: compute the place again when reading, or record it?

| Option | Costs | Gives |
|---|---|---|
| Compute again | all readers need the same list of nodes, and the history of it | no metadata |
| **Record the nodes in the stripe** | 24 bytes of numbers per stripe of 4 MiB | a shard may be anywhere, and nothing must move before it can be read |

## Decision

`Placement` ranks the nodes by the score `-weight / ln(u)`, where `u` is a hash of blob, stripe and node, and takes the best that fit the zone rule. The result
is written into the stripe row. The next nodes in the ranking are spares for a node that fails during the write.

The zone rule is soft. If too few zones are alive, a stripe is written with a weaker spread and counted in the metric `objects.stripes.weak.spread`.

## Consequences

- With ten nodes and an eleventh added, a test measures that only shards for the new node change place: about 6/11 of a shard per new stripe, and none between old nodes.
- Because the place is recorded, adding a node moves no old data. New writes fill it. The code has no rebalancer; a node is emptied with *drain*.
- Ranking costs one hash per node: nothing for 7 nodes, noticeable for 10,000. Then one ranks zones and racks before nodes.
- With zones of 3, 2 and 2 nodes the rule forces every coded stripe onto all nodes of the two small zones. They fill faster than the large one. Zones should be of equal size;
  production has three times three.

## When to choose differently

- **Thousands of nodes:** group stripes into some thousand placement groups and record the nodes per group. A lost node then means changing some
  hundred rows and not millions, and the metadata per stripe is a group number.
- **If data must move to where there is space:** a central allocator that knows the fill level of every volume.
