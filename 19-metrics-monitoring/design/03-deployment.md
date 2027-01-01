# 03 Deployment

## On one computer

`./run.sh up` builds three images and starts four containers. All ports are bound to 127.0.0.1.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--on-one-computer.dark.svg">
  <img alt="On one computer diagram" src="diagrams/deployment--on-one-computer.light.svg">
</picture>

| Container | Port here | Limit | Volume |
|---|---|---|---|
| metrics-a | 20900 | 384 MB | metrics-a |
| metrics-b | 20901 | 384 MB | metrics-b |
| alert-router | 20902 | 192 MB | router |
| demo-shop | 20903 | 224 MB | none |

Together 1 184 MB. The containers run without root, with a read-only file system, and without any Linux capability.

The local configuration (`deploy/compose/metrics.yaml`) uses blocks of two minutes instead of two hours, so that cutting, merging and coarse copies can be seen while you wait. The code is the same.

## In Kubernetes

`deploy/k8s` has a base and two overlays. They were rendered with `kubectl kustomize`, not applied to a cluster.

- `metrics-server` is a **StatefulSet** with two pods and a volume for each. The pods must run on different nodes. They are updated one after the other, so a bad version or configuration stops at the first.
- The startup probe allows ten minutes, because a long log takes time to replay. The liveness probe does not look at the store: restarting a server because its disk is slow makes everything worse.
- `alert-router` is a StatefulSet with one pod. While it restarts, the servers go on repeating their alerts.
- A headless service gives each server a name, because they scrape each other.
- The secret with the API token is made by the platform and is not in the repository.

| Overlay | Servers | Memory | Disk |
|---|---|---|---|
| dev | 1 | 384 MB | 5 GB |
| prod | 2 | 6 GB | 500 GB |

## Rolling out a new version

1. `metrics-server-1` stops: no new requests, running ones finish, the log is forced to the disk.
2. It starts with the new version, replays its log and becomes ready. Its graphs have a gap of that length.
3. Only then does `metrics-server-0` follow. Alerts never stop, because one of the two is always evaluating.

## Going back

Blocks carry a version number. A version that does not know it refuses to start instead of reading nonsense. The version has been 1 from the beginning, so today every step back is possible.
