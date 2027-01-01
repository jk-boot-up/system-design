# Sequences

## A route

```mermaid
sequenceDiagram
  participant P as Page
  participant N as RouteController
  participant L as Planner
  participant R as RoadsNow
  participant H as Metric.Query
  P->>N: GET /api/v1/routes?from&to&alternatives=2
  N->>L: plan
  L->>R: now()
  R-->>L: snapshot 57
  L->>L: put both ends on open roads
  L->>H: search with up to two starts and ends
  H-->>L: roads of the best way and of alternatives
  L->>L: arrival time, directions, line
  L-->>P: 200, "live", weights 57
```

The snapshot is read before the ends are put on roads, because a closed road must not become the start. An earlier version did it the other way round, and a trip that began beside a closed bridge was told that there is no way.

## A jam becomes a detour

```mermaid
sequenceDiagram
  participant V as Vehicles
  participant T as Position endpoint
  participant K as Kafka
  participant M as MatchWorker
  participant A as AggregateWorker
  participant N as Each navigation node
  loop every 2 s
    V->>T: positions
    T->>K: gps-positions, key vehicle
    K-->>T: stored
    T-->>V: 202
  end
  K->>M: positions
  M->>K: road-observations
  M->>K: commit own place
  K->>A: observations
  loop every 5 s
    A->>K: region-speeds, whole region
  end
  K->>N: newest speeds
  N->>N: new snapshot, swap
```

The answer 202 comes after the log has stored the positions. From there on, nothing is lost by a crash.

## The traffic node dies

```mermaid
sequenceDiagram
  participant K as Kafka
  participant O as Old node
  participant W as New node
  participant N as Navigation
  O--xK: killed
  Note over N: keeps the last speeds, their weight falls
  W->>K: join the groups
  K-->>W: partitions after the old session has expired, 10 s
  W->>K: offsets of five minutes ago
  W->>K: read up to the end seen at the start
  W->>K: region-speeds again
  K->>N: newer report, traffic is live again
```

## Closing a bridge, twice

```mermaid
sequenceDiagram
  participant O as Operator
  participant T as Traffic node
  participant D as PostgreSQL
  participant N as Navigation nodes
  O->>T: PUT /closures/works-7
  T->>D: INSERT ... ON CONFLICT DO NOTHING
  T--xO: answer lost
  O->>T: PUT /closures/works-7 again
  T->>D: the row exists and says the same
  T-->>O: 200
  N->>D: active closures, every 2 s
  N->>N: new snapshot without the bridge
```
