# 1. Consistent hashing and replication

Length: about 6 minutes (about 780 words). Checked against: [ADR 0001](../adr/0001-dynamo-style.md), [ADR 0006](../adr/0006-static-membership.md), `core/HashRing.java`, `application.yml` (virtual-nodes 128, n 3).
Acronyms spelled out: none beyond N (the number of copies).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. With four nodes, which node holds a key? The answer must be the same for everyone, and must survive adding a node. That is consistent hashing.

## Scene 2: The naive way fails (70 s)
**On screen:** INPUT: `node = hash(key) mod 4`. Adding a fifth node changes the formula to `mod 5`. RESULT: about four of every five keys move.
**Narration:** The naive way is: hash the key, and take the remainder after dividing by the number of nodes. It works until the number changes. With five nodes instead of four, almost every key has a new owner. The whole cluster would have to move its data at once.

## Scene 3: The ring (90 s)
**On screen:** a circle from 0 to 2⁶⁴; node points; a key lands on the circle and an arrow goes clockwise to the first node point.
**Narration:** Put the hash values on a circle. Each node is placed on the circle. A key is hashed onto the same circle, and belongs to the first node clockwise. [pause] Now add a node. It takes over only the keys between itself and the node before it. About one key in five, in a cluster that grows from four to five. Nothing else moves.

## Scene 4: Virtual nodes (70 s)
**On screen:** each node drawn at 128 points on the ring, colours mixed evenly; compare with 1 point each, uneven arcs.
**Narration:** With one point per node, the arcs are uneven, and one node can own a large share. So each node takes one hundred twenty eight points on the ring, named from the node and a counter. Many small arcs even out the load.

## Scene 5: The preference list (80 s)
**On screen:** INPUT: key. Walk clockwise collecting DISTINCT nodes until three. RESULT: replicas `[kv3, kv1, kv4]`; stand-ins `[kv2]` next.
**Narration:** One copy is not enough. Walk clockwise from the key, and collect the first three different nodes. That is the preference list, the place where the key lives. Several points of one node may come first, so the walk skips repeats. [pause] The next nodes after the list are the stand ins. They help if a real owner is down.

## Scene 6: Membership is configuration (70 s)
**On screen:** a config file with the four pod names; text "change size = rolling restart".
**Narration:** How does a node know the others? From configuration. In Kubernetes, the names of the stateful set pods. There is no gossip and no failure detector. It is simple, and it is enough for a cluster that changes size rarely. To change the size, do a rolling restart with the new list. Keys move to new owners, and are found again by read repair. Dynamic membership is a later item, not done.

## Scene 7: Closing (15 s)
**Narration:** A ring, many points per node, and walk clockwise for the copies. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
