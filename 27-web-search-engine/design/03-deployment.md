# Deployment

One image, three roles. `SEARCH_ROLE` decides whether a container is a leaf, a root or the builder. The roles share the index code and the messages between
them, so one version number describes all of them; see [ADR 0008](adr/0008-one-program-three-roles.md).

## On this computer

```mermaid
flowchart TB
  subgraph host[127.0.0.1]
    p1[21700]
    p2[21710 to 21713]
    p3[21732]
  end
  subgraph compose[compose project web-search-engine]
    root[root<br>320 MB]
    subgraph s0[shard 0]
      l0a[leaf-0a<br>288 MB]
      l0b[leaf-0b<br>288 MB]
    end
    subgraph s1[shard 1]
      l1a[leaf-1a<br>288 MB]
      l1b[leaf-1b<br>288 MB]
    end
    builder[builder, ends<br>384 MB]
    pg[(postgres<br>160 MB)]
  end
  p1 --> root
  p2 --> s0 & s1
  p3 --> pg
  root --> s0 & s1
  s0 & s1 -->|read the log| pg
  root -->|page changes| pg
  builder --> pg
```

The limits add up to 320 + 4 × 288 + 384 + 160 = **2016 MB**; the builder ends before the leaves start, so at most 1632 MB are in use afterwards. Every leaf counts on one
processor (`ActiveProcessorCount=1`), like a small machine of its own. A hard limit would be worse: the kernel stops the whole program for the rest of each 100 ms as soon as its share is used up, and measured
95th percentiles of the leaves rose to 65 to 154 ms. For the same reason the Kubernetes files *request* processors and set no limit. The start order is a chain of conditions: the database is healthy, the
builder has *ended successfully*, the leaves have caught up with the log, then the root starts.

## In Kubernetes

```mermaid
flowchart TB
  edge[Edge namespace<br>TLS, rate limits] --> svc[Service root]
  svc --> root[Deployment root<br>3 to 12 pods]
  root --> h0[Headless service leaf-0] --> ss0[StatefulSet leaf-0<br>2 pods, a volume each]
  root --> h1[Headless service leaf-1] --> ss1[StatefulSet leaf-1<br>2 pods, a volume each]
  ss0 & ss1 --> pg[(PostgreSQL<br>data namespace)]
  cron[CronJob ranker<br>every night] --> pg
```

| Decision | Reason |
|---|---|
| A StatefulSet for each shard | a pod keeps its volume, so after a restart it reads only the changes it missed |
| Headless services | the root must know the single copies: it chooses the faster one and sends a second call to *another* one. A balancer in between makes both impossible |
| Copies of a shard never on one node | a required anti-affinity rule; otherwise one broken machine takes a whole shard away |
| At most one copy of a shard down at a time | a disruption budget for each shard, not one for all leaves |
| The root scales by processor use, the leaves do not scale by themselves | a new leaf has to build or copy its shard first; that is a planned change, not a reaction of a minute |
| `SEARCH_FAULTS` is absent | without it nobody can slow a leaf down or go around the cache |

`kubectl kustomize deploy/k8s/overlays/dev` and `…/prod` show the files. The development overlay runs one copy of each shard and tells the root so.

## Releasing a new version

Leaves first, one copy of each shard at a time, then roots. A new leaf must understand old questions, so fields are only ever added to the messages. When the *segment format*
changes, its version number changes too: the new leaf refuses the old files, starts empty and reads the whole log while its twin goes on answering.
