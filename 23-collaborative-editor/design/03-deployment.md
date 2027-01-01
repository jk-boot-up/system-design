# Deployment

## On this computer

`./run.sh up` starts four containers in the Docker Compose project `collaborative-editor`. All ports are open to this computer only.

| Container | Port | Memory limit |
|---|---|---|
| PostgreSQL 18.7 | 21332 | 256 MB |
| Redis 8.4.8 | 21379 | 96 MB |
| editor-1 | 21310 | 384 MB |
| editor-2 | 21311 | 384 MB |

Together 1,120 MB. There is no load balancer: the page gets the addresses of both servers from `/api/v1/servers` and changes to the other one when its own is gone. In Kubernetes that list is empty and the ingress does the choosing.

## In a cluster

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/deployment--in-a-cluster.dark.svg">
  <img alt="In a cluster diagram" src="diagrams/deployment--in-a-cluster.light.svg">
</picture>

`deploy/k8s` holds a base and two overlays. `kubectl kustomize deploy/k8s/overlays/prod` shows the result.

- **A plain Deployment, not a StatefulSet.** A server has no name that anybody depends on and no disk. The pod's name is used only to tell its messages on the bus from others.
- **No sticky sessions.** They would do no harm and bring nothing: the second connection of a client may land anywhere.
- **Rolling out moves people.** A server that stops closes its connections with code 1012; the clients wait a random moment and go elsewhere. So pods are replaced one at a time, with 20 seconds between them, and scaling down takes away at most one pod in five minutes.
- **Each server has a limit.** 500 connections with 384 MB, 1,500 with 768 MB. A full one refuses, so that a dead server cannot pull the next one down. The number of pods follows from it: 34 for 50,000 people.
- **Scaling up helps slowly.** Open connections stay where they are. New ones go to the server with the fewest.
- **Secrets** (`editor-service-secrets`: database user, password, token secret) are made by the platform. Without a token secret of at least 32 characters the service does not start.

## Changing the format of stored data

Snapshots and updates begin with a version number. A new version is rolled out in two steps: first a release that can read both and writes the old one, then a release that writes the new one. Otherwise an old server that is still running during the roll-out would meet snapshots that it cannot read.
