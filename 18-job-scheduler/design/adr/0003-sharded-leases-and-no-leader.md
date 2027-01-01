# 0003 Every node fires for its own shards; there is no leader

## Context

Two nodes must not both fire the same job, and no job may be without a node for long. Somebody has to decide who is responsible.

## Options

| Option | Takeover after a crash | Cost |
|---|---|---|
| One leader fires everything | the lease time, for **all** jobs | the other nodes idle; the leader's memory and transactions are the limit |
| All nodes try every job, the database picks a winner | none | with N nodes each job is loaded N times and N − 1 firing transactions are wasted |
| Consistent hashing with a membership service | depends on the service | needs ZooKeeper, etcd or gossip, and still a guard for the time in which nodes disagree |
| **64 shards, each with a lease in the database** | **the lease time, for the dead node's share only** | a table with 64 rows, renewed every 3 s |

## Decision

A job gets a shard from its identifier, for life. A node holds shards with leases of 10 seconds in `shard_lease`. Every 3 seconds it says that it is alive, counts the live nodes, and moves towards its fair share:
64 divided by the number of nodes, rounded up. It takes free shards when it has too few and gives some back when it has too many. No node tells another what to do.

Each change of owner raises the shard's **epoch**. The firing transaction reads the lease row with `FOR SHARE` and compares owner and epoch. A node that was frozen for a minute and wakes up in the middle of firing finds
another epoch and writes nothing. A takeover waits for running firing transactions, because its update needs the same row.

The owner also stops by itself: it counts the lease from *before* it asked for the renewal and subtracts two seconds.

## Consequences

- With two nodes a crash delays half of the jobs, by at most 10 s of lease plus 3 s until the next round. A planned stop gives the shards back and costs at most one round.
- 64 shards mean at most 64 useful nodes. One node fires thousands of jobs per second, so this is far away.
- Changing the number of shards needs a migration of `job.shard`. It is a constant in the code for that reason.

## When to choose differently

If one node is enough and ten seconds of standstill are fine, a single leader with one lease row is less code. If the company already runs a consensus store for other services, keep the leases there and keep the
epoch check in the database all the same.
