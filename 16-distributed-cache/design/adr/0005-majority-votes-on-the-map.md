# 0005 Voters decide who is in
**Accepted.**

## Context
When a node is silent, somebody must decide that its keys belong to others now. If two sides decide differently, two nodes answer for the same key: deletes go to one of them, and readers of the other see old values. If nobody can decide, a dead node stays on the map.

## Options
| Option | What it gives | What it costs |
|---|---|---|
| Each client decides for itself | No protocol at all | One client with a bad network moves keys for itself only: old values with no failure anywhere else |
| One coordinator | Simple; one view | It is down when the machine under it is down, and its own bad link looks like a dead cluster |
| Gossip without votes | Scales to hundreds of nodes, no fixed roles | After a split both halves go on, each with a map of its own |
| A consensus store beside the cache (etcd, ZooKeeper) | Proven agreement | Three more processes to run, about 100 MB each, for one value that changes a few times per month |
| Votes of a few nodes of the cache (chosen) | No other system; no change without a majority | About 250 lines that must be right; three nodes have a special role |

## Decision
Three nodes (or five) are voters. A voter that sees a difference between the map and what it hears proposes the next map. It counts when a majority agrees. A voter agrees once per epoch, only to a proposal that starts from its own map, and only if it cannot hear the removed node either. While its vote for a map without a node may still count, it does not confirm that node. (The simulation found that this rule was missing: a voter could agree to remove a node, hear it again a moment later and confirm it, so that the node answered for some milliseconds after its removal.)

A node that has not been confirmed by a majority for 800 ms stops answering. The others need 1,000 ms of silence before they remove it, and it counts from an earlier moment than they do, so it is silent first. A pause of the whole process ends the same way, because the clock is compared on every request.

## Consequences
- A dead node is replaced after 0.9 to 1.7 seconds (simulated time in `MembershipTest`, measured again on the stack in document 14). Until then reads go to the copy.
- With two of three voters gone, the cache is off and the applications use the database, within their limit of concurrent loads.
- `MembershipTest` plays 120 random histories with lost messages, one-way cuts, crashes and restarts, and checks after every message that no epoch has two maps and that no removed node still answers.
- Votes are kept in memory only. A voter that restarts abstains for 800 ms, longer than a proposal lives. That relies on time; writing the vote to a disk would not. For a cache that is good enough, for a lock service it would not be.
- When a node **joins**, the old owner may answer for up to one ping (250 ms) after the new one started. A delete can go to the wrong one of the two in this moment. The second delete of record 0006 closes that gap.

## When to choose differently
If the company already runs etcd or Kubernetes leases for other things, put the map there. Above some hundred nodes, let gossip find the failures and leave only the decision to the voters.
