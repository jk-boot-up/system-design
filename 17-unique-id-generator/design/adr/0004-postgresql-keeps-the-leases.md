# 0004 PostgreSQL keeps the leases

## Context
Somebody has to remember which worker number is reserved up to which time. The load is tiny: one update every ten seconds for each node. For 1024 nodes that is
102 updates a second; for the usual three nodes, one every three seconds. What matters is that a confirmed write is never forgotten.

## Options
| Option | What it costs |
|---|---|
| etcd or ZooKeeper | Made for this, survives the loss of a node by itself. A three-node cluster to run, back up and upgrade, for a table of 1024 rows |
| Redis with `SET NX PX` | Fast and simple. Replication is asynchronous, so a failover can forget a lease that was confirmed; that is exactly the fault we must not have |
| Kubernetes StatefulSet ordinal | Nothing to run. A pod that is deleted by force can live on for a while beside its replacement with the same number, and nothing remembers the last used time |
| **PostgreSQL** | One table with 1024 rows. Needs a synchronous standby to survive a failover without forgetting |

## Decision
PostgreSQL, because the number series (decision 0005) need a transactional store anyway, and nearly every company already runs one. A node takes a number
with one statement: the free row that has rested longest, `FOR UPDATE SKIP LOCKED`. Nodes that start together take different rows at once instead of queueing
for the same one; `PostgresIT` starts a hundred. A renewal is a conditional update on the `epoch`, which grows with every new holder, so a message that arrives late
changes nothing.

## Consequences
- The hot path never touches the database. Its speed plays no role; only its durability does.
- New nodes cannot start without the database. Running nodes live on their window.
- The row that rested longest also has the oldest `reserved_until`, which leaves the most room for a node whose clock is slow.

## When to choose differently
Where etcd or ZooKeeper is already run by a team that knows it, use it. In several regions, give each region its own range of worker numbers and its own database:
a lease across an ocean ties every region to the health of one.
