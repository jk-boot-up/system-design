# System, module and service diagrams

## System
```mermaid
flowchart LR
  subgraph Callers
    O[order service]
    M[message service]
    F[file service]
  end
  subgraph IDS[unique-id-generator]
    API[id-service, 3 to 12 nodes]
    DB[(PostgreSQL + standby)]
  end
  O -->|orders series, snowflake| API
  M -->|snowflake, batches| API
  F -->|uuid7| API
  API -.-> DB
  OP[Operator] -->|create series, read codes| API
```

## Modules
```mermaid
flowchart TB
  api[api<br/>controller, problem details] --> core
  api --> series
  api --> lease
  lease[lease<br/>keeper, runner, PostgreSQL store] --> core
  series[series<br/>allocators, PostgreSQL store] --> core
  core[core<br/>layout, window, generators, ranges, codes]
```

`core` depends on nothing but the JDK. The arrows only point downwards.

## Service
```mermaid
flowchart LR
  T[Tomcat, virtual threads] --> C[IdController]
  C --> G[SnowflakeGenerator]
  C --> U[UuidV7Generator]
  C --> N[NumberSeries]
  C --> P[PublicCode]
  K[lease-keeper thread] --> L[LeaseKeeper]
  L --> G
  L --> H[(connection pool, 4)]
  N --> H
```

## Folder
| Path | Content |
|---|---|
| `services/id-service/src/main` | The service |
| `services/id-service/src/test` | Unit, simulation, HTTP and container tests |
| `services/id-service/src/bench` | JMH micro-benchmark and the index benchmark |
| `deploy/compose`, `deploy/k8s` | Local stack and Kubernetes |
| `tests/e2e`, `tests/performance` | Smoke test, demonstration, load test, results |
