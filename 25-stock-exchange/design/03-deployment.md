# Deployment

## On this computer

`./run.sh up` starts the Docker Compose project `stock-exchange`.

```mermaid
flowchart LR
  subgraph host[127.0.0.1]
    P1[21501]; P2[21511, 21512]; P3[21521, 21522]; P4[21532]
  end
  P1 --> G[gateway, 384 MB]
  P2 --> EA[engine-a, 320 MB] & EB[engine-b, 320 MB]
  P3 --> EA & EB
  P4 --> D[(postgres, 192 MB)]
  G --> EA & EB
  G --> D
  EA <--> EB
  EA & EB -.-> D
```

| Port | What |
|---|---|
| 21501 | Gateway: web page, REST, live stream, health, metrics |
| 21511, 21512 | Order port of engine-a and engine-b (binary) |
| 21521, 21522 | Admin port of engine-a and engine-b: `/health/live`, `/health/ready`, `/state`, `/metrics`, `/snapshot` |
| 21532 | PostgreSQL |
| 21590 | Prometheus, only with the profile `metrics` |

Each engine has its own volume for journal, events and snapshots. An engine that lost its place ends with code 3, and Compose starts it again; it then reads the witness row and follows.

## In production

```mermaid
flowchart TB
  subgraph za[Zone A]
    E0[engine-0, own NVMe disk] ; G1[gateway]
  end
  subgraph zb[Zone B, a few kilometres away]
    E1[engine-1, own NVMe disk] ; G2[gateway]
  end
  subgraph zc[Zone C]
    W[(witness database)]; G3[gateway]
  end
  E0 <-->|private line| E1
  E0 -.-> W
  E1 -.-> W
  LB[load balancer] --> G1 & G2 & G3
  G1 & G2 & G3 --> E0 & E1
  G1 & G2 & G3 --> H[(history database with replicas)]
```

The manifests in `deploy/k8s` describe this with one base and two overlays (`kubectl kustomize deploy/k8s/overlays/prod`).

| Choice | Reason |
|---|---|
| `StatefulSet` with two pods for the engine | A node must come back with its name and its journal |
| `podManagementPolicy: Parallel` | The second node must not wait until the first is ready: the first may be waiting for the second |
| `updateStrategy: OnDelete` | A new version goes to the standby first, by hand, outside trading hours |
| Whole CPUs, requests equal to limits | With the static CPU manager the engine's threads keep their cores |
| A headless service that also lists pods that are not ready | The nodes find each other before they are ready; clients try both |
| Anti-affinity by host | Both copies on one machine would be one copy |
| `Deployment` with autoscaling for the gateway | It has no state of its own |

The distance between the two zones is part of the latency of every order: 100 km of glass fibre are about 1 ms for the way there and back.

## A new version

1. After the close, take a snapshot on the primary: `POST /snapshot`.
2. Start the standby with the new version. It loads its snapshot and follows. Digests are compared at every 1,024th command.
3. Stop the primary. The standby takes over within about two seconds.
4. Start the old primary with the new version.

If the new version changes the rules of matching, this is not allowed while commands flow, because both nodes would compute different things from the same command. The digests
would stop the standby. Such a change starts from a snapshot of the closed exchange, on both nodes.

## Storage

Journal and event files grow. 100 million commands a day are 6.4 GB for the journal and, with about three events each, 24 GB for the events. Segments of closed days are copied to
an archive and removed after a snapshot made later than them. That job is not part of this repository; the manifests give 50 GB for each node.
