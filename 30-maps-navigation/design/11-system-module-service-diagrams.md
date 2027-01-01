# Modules

## Who may know whom

```mermaid
flowchart TD
  subgraph app["app: Spring, HTTP, Kafka, SQL"]
    navigation & traffic & fleet --> shared
  end
  subgraph core["core: plain Java"]
    route --> city
    match --> city
    match --> route
    trafficcore[traffic] --> match
    trafficcore --> city
    tile --> city
    tile --> trafficcore
    sim --> trafficcore
    sim --> match
  end
  shared --> core
  navigation --> core
  traffic --> core
  fleet --> core
```

- `core` knows nothing of `app`, nor of Spring, Kafka or HTTP.
- The three role packages do not know each other. They speak through the log, the database and HTTP.
- `core.sim` is the simulated world. Only the fleet uses it, with one exception: `ProfileJob` takes the usual speeds from it, because a city that has been running for a minute has no past.

## The system in its surroundings

```mermaid
flowchart LR
  D[Driver] --> CDN[Delivery network] --> GW[Gateway: identity, limits]
  GW --> NAV[navigation]
  GW --> TRA[traffic]
  OPS[Operator] --> GW
  NAV --- LOG[(Kafka)] --- TRA
  NAV --- SQL[(PostgreSQL)] --- TRA
  MON[Prometheus] -.-> NAV & TRA
```

The delivery network, the gateway and Prometheus are drawn because the design counts on them. They are not part of the local stack.

## Package sizes tell where the work is

| Package | Task |
|---|---|
| `core.route` | Five searches, the order, the local search of the matcher |
| `core.city` | Generator, graph, projection |
| `core.match` | Grid, Viterbi, tracker of a vehicle |
| `core.traffic` | Aggregation, trust, weights, arrival time |
| `core.tile` | Tile format, clipping, simplifying, cache |
| `app.navigation`, `app.traffic`, `app.fleet` | The three roles |
