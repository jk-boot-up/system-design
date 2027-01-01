# Deployment

## On this computer

`./run.sh up` starts seven containers with 1 920 MB of memory limits in total.

```mermaid
flowchart TB
  subgraph net[Compose network]
    J[judge-service 448 MB<br/>127.0.0.1:21980] --> P[(PostgreSQL 256 MB<br/>127.0.0.1:21932)]
    A1[agent-1 160 MB<br/>127.0.0.1:21981] --> J
    A2[agent-2 160 MB<br/>127.0.0.1:21982] --> J
  end
  subgraph none1[No network]
    S1[sandbox-1 448 MB<br/>1 processor]
  end
  subgraph none2[No network]
    S2[sandbox-2 448 MB<br/>1 processor]
  end
  A1 <-->|volume link-1| S1
  A2 <-->|volume link-2| S2
```

The sandbox gets 448 MB: about 45 MB for the supervisor, up to 256 MB for the compiler or a program with its virtual machine, 32 MB for the folder of the submission, and the rest as distance to the hard limit.
Swap is off (`memswap_limit` equals `mem_limit`), because a program that swaps becomes slow instead of being stopped, and slows its neighbours.

The Docker socket is mounted nowhere. A runner that starts a new container for each submission would need that socket, and whoever holds it owns the host.

## In Kubernetes

`deploy/k8s` holds a base and two overlays. judge-service is an ordinary web service with three copies. A runner is a pod with two containers.

```mermaid
flowchart LR
  E[Edge] --> J[judge-service<br/>3 to 12 pods]
  J --> D[(PostgreSQL<br/>primary and standby)]
  subgraph pool[Own node pool, tainted]
    R[runner pods, 2 to 200<br/>agent + sandbox, gVisor]
  end
  R --> J
  M[Metrics adapter] --> H[Autoscaler]
  J -. judge_runners_desired .-> M
  H -.-> R
```

| Topic | Compose | Kubernetes | Why it differs |
|---|---|---|---|
| Network of the sandbox | none | shared inside the pod; seccomp allows no internet socket; a policy allows only judge-service and the name service | Containers of one pod share one network |
| User 0 in the container | real user 0 without rights | mapped to a powerless user (`hostUsers: false`), or a gVisor kernel in prod | Docker Desktop has no per-container user mapping |
| Kernel | shared with the virtual machine | gVisor in prod | A kernel fault is the one hole that a container cannot close |
| Processor | `cpus: 1.0` | whole core, request equal to limit | Exclusive cores with the static CPU manager |

Runner nodes are kept apart by a taint: if a submission did reach the node, it would find only other submissions there. The seccomp profile must lie on each node before the pods start; put it into the node image.

## Rolling out

- **judge-service**: graceful shutdown of up to 25 seconds; long polls end by themselves. Migrations run at start-up and only add.
- **Runner**: on SIGTERM the agent finishes the task in hand and claims no other. If it is killed anyway, the lease runs out and another runner repeats the task.
- **A new language version** changes running times. Deploy it between contests and judge a set of known programs before and after.
