# 03 Deployment

## On this computer

```mermaid
flowchart TB
  subgraph compose [Compose project job-scheduler, 1.4 GB]
    PG[(postgres 320 MB<br/>:20832)]
    S1[scheduler-1 320 MB<br/>:20881]
    S2[scheduler-2 320 MB<br/>:20882<br/>clock 10 minutes fast]
    W1[worker-1 160 MB<br/>:20891]
    W2[worker-2 160 MB<br/>:20892]
    T[target 128 MB<br/>:20895]
  end
  S1 --> PG
  S2 --> PG
  W1 --> S1
  W1 --> S2
  W2 --> S1
  W2 --> S2
  W1 --> T
  W2 --> T
```

`./run.sh up` builds and starts it. All ports are on `127.0.0.1`. Two of everything that can fail, because the interesting behaviour begins with two.

## In a cluster

`deploy/k8s` has a base and two overlays. `kubectl kustomize deploy/k8s/overlays/prod` renders them; they have not been applied to a real cluster.

| Part | Replicas | Reason |
|---|---|---|
| scheduler-service | 3, spread over zones, at least 2 during maintenance | for failure, not for load; a rolling update hands shards over one node at a time |
| worker-service | 3 to 40, by processor load | the work decides |
| PostgreSQL | one primary, one synchronous replica in another zone | not part of these files: use the platform's database |

**Scaling workers.** Processor load says little about workers that mostly wait. The better signal is the number of ready tasks. It needs a metrics adapter (KEDA with a PostgreSQL query, or Prometheus), which not every cluster has, so the base uses the processor.

**Stopping.** A scheduler pod gets 45 seconds. It leaves the load balancer, lets waiting claims go, finishes firing and gives its shards back. A worker pod gets 90 seconds, of which 60 are for finishing tasks. Whatever still runs is handed back.

**Database changes** run through Flyway when a node starts. During a rolling update old and new nodes work side by side, so a change must suit both: add first, remove one release later.

**Network rules.** Workers may reach the schedulers and the target and nothing else. They run other people's inputs and must not see the database.

## What a second region would mean

One region is active. The other has an asynchronous replica of the database and scheduler nodes with `SCHEDULER_NODE_ENABLED=false`. After a failover the misfire policies deal with the gap. Runs that were not copied yet are fired again, with the same planned time but a new run identifier; targets that
use the planned time in their effect key stay correct.
