# System, module and service diagrams

## System

```mermaid
flowchart LR
  person([Contestant]) --> judge[Online judge]
  admin([Contest administrator]) --> judge
  judge --> metrics[Prometheus and alerts]
  judge --> scaler[Autoscaler of the cluster]
```

## Modules

```mermaid
flowchart TB
  subgraph js[judge-service]
    api[api: HTTP, tokens, problem documents] --> service[service: life of a submission, contests, signals]
    service --> store[store: SQL]
    service --> core[core: fair order, test plan, board, copies, runner plan]
  end
  subgraph runner[runner]
    agent[agent: claims, lease, cache] --> wire[wire: frames]
    sandbox[sandbox: supervisor, cage] --> wire
    agent --> rcore[core: verdicts, checkers, limits, preflight]
    sandbox --> rcore
  end
  api -. HTTP and JSON .- agent
```

`core` depends on nothing in both services. The two services share no code: the JSON of `/internal/v1` is the contract between them, and it can change on one side as long as the other side ignores fields that it does not know.

## Services

```mermaid
flowchart LR
  subgraph trusted[Trusted network]
    j1[judge-service] --> pg[(PostgreSQL)]
    j2[judge-service] --> pg
  end
  subgraph fleet[Runner fleet]
    r1[agent + sandbox]
    r2[agent + sandbox]
    r3[agent + sandbox]
  end
  r1 --> j1
  r2 --> j2
  r3 --> j1
```

Connections always start at the runner. A runner needs no open port and no fixed address, can sit in another network, and can disappear at any moment without anybody having to know its name. All nodes of judge-service are equal: each may take a claim, a result or a sweep, and
row locks decide who was faster.

## Folders

| Path | Holds |
|---|---|
| `services/judge-service` | API, queue, verdicts, contests, browser page |
| `services/runner` | Agent and sandbox, launcher script, seccomp profile, hostile samples |
| `examples` | Programs that get each verdict |
| `deploy` | Compose stack and Kubernetes manifests |
| `tests` | Journey, attack script, demo, load test |
