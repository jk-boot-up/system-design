# 11 Systems, modules and services

## System boundary

```mermaid
flowchart LR
  subgraph us [Job scheduler]
    SS[scheduler-service]
    PG[(PostgreSQL)]
  end
  subgraph teams [Other teams]
    OW[Services that own jobs]
    WK[Workers with their handlers]
    TG[Targets]
  end
  OW --> SS
  WK --> SS
  SS --- PG
  WK --> TG
```

The scheduler never calls anybody. Owners call it, workers call it, and the effect happens between worker and target. So it needs no address of any other system, and an outage of a target cannot block it.

## Modules of scheduler-service

```mermaid
flowchart TB
  api --> node
  api --> store
  node --> store
  node --> core
  store --> core
```

| Module | Holds | May be replaced by |
|---|---|---|
| `core` | cron, wheel, misfires, backoff, graph, shares; pure functions and data | nothing; this is the subject |
| `store` | SQL and transactions | another database with row locks that can be skipped |
| `node` | threads, wheel owner, leases, notifications | |
| `api` | HTTP, checks, tokens, dashboard | gRPC |

## Services

| Service | State | Scales with | Repository folder |
|---|---|---|---|
| scheduler-service | none that matters; the wheel is a copy | number of jobs, up to 64 nodes | `services/scheduler-service` |
| worker-service | none | amount of work | `services/worker-service` |
| target (demo) | in memory | not at all; it stands for somebody else's system | same image as the worker |

The two services share no code. The worker has its own three-call client, as a team with another language would.
