# 03 Deployment

## On this computer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--on-this-computer.dark.svg">
  <img alt="On this computer diagram" src="diagrams/deployment--on-this-computer.light.svg">
</picture>

Two service nodes and not one, because the interesting mistakes need two: a retry that lands on the other node, two relays, two nodes that want to close the same board.

## In Kubernetes

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--in-kubernetes.dark.svg">
  <img alt="In Kubernetes diagram" src="diagrams/deployment--in-kubernetes.light.svg">
</picture>

| File | What it decides |
|---|---|
| `base/deployment.yaml` | readiness includes PostgreSQL but not Redis; 10 s pause before stopping so that the load balancer can let go |
| `base/redis.yaml` | stable names `redis-0`, `redis-1`; no volume; 3 GB of data in 4 GB of memory |
| `base/pdb.yaml` | at most one Redis pod is moved at a time |
| `base/networkpolicy.yaml` | who may talk to whom |
| `overlays/dev`, `overlays/prod` | size only |

PostgreSQL is not in these files. It holds the only copy that matters and belongs to a managed service or an operator, with a standby and backups. The files render with `kubectl kustomize`; they have not been applied to a cluster.

## Why readiness does not ask Redis

If it did, the loss of one Redis would take every service pod out of the load balancer at the same moment. Scores would be refused although PostgreSQL could take them. Without Redis the service is slower. Without PostgreSQL it can only show boards, so that check stays in.

## Releasing a new version

1. The database change goes first and must suit the old version too: add, then use, then remove in a later release.
2. Pods are replaced one by one. A stopped pod finishes its requests (graceful shutdown, 20 s).
3. Between commit and delivery a pod may still be killed. The outbox covers that, so no release needs a quiet hour.
4. A change of `LEADERBOARD_SHARDS` or `REDIS_NODES` moves players to other shards. Follow "Add a Redis node" in the [runbooks](15-runbooks.md).
