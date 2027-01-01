# 03 Deployment

## On this computer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--on-this-computer.dark.svg">
  <img alt="On this computer diagram" src="diagrams/deployment--on-this-computer.light.svg">
</picture>

The default stack may use 5 × 192 + 128 = 1,088 MB; the tools add at most 304 MB while they run. Every node has its own volume. All ports are open only on
127.0.0.1: nodes 21801 to 21805, PostgreSQL 21832. The ports between the nodes are not published at all.

## In production

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--in-production.dark.svg">
  <img alt="In production diagram" src="diagrams/deployment--in-production.light.svg">
</picture>

The files are in `deploy/k8s`. What matters in them:

| Setting | Reason |
|---|---|
| `StatefulSet`, not `Deployment` | Each node has a name, a number and a disk that belong together. A node that returns with another node's disk would vote twice |
| Required anti-affinity by machine, spread over zones | Two nodes that fail together are one failure too many |
| `podManagementPolicy: Parallel` | A node is ready only when there is a leader. Started one by one, the first would wait for ever for the third |
| `publishNotReadyAddresses` | For the same reason: the nodes must find each other before they are ready |
| `maxUnavailable: 1` in the disruption budget | During maintenance one more failure is still survivable |
| No processor limit | A throttled leader misses its heartbeats and is replaced |
| Liveness asks only "does the process answer?" | Restarting a node because there is no leader makes the search for one harder |
| No autoscaler | The number of members is part of the protocol, not a matter of load |

The `dev` overlay runs three nodes with 256 MB each and lets them share a machine.

## Rolling update

The pods are replaced one at a time, the highest number first. A node that is asked to stop and leads hands leadership to the follower that is furthest
ahead, then finishes its open requests. The new version must be able to read the old log and snapshot. A new kind of command may be *sent* only when
every node *understands* it: a node stops at a command it does not know, because skipping it would make its table differ. So a new command needs two
releases, the first to understand it and the second to use it.
