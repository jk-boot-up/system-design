# System, modules, services

## From far away

```mermaid
flowchart TB
  MEM[Member with a browser or a program] --> EX[Stock exchange]
  OP[Operator: deposits, halts] --> EX
  PUB[Everybody: prices] --> EX
  EX --> MON[Monitoring]
```

## Services

```mermaid
flowchart LR
  GW[exchange-gateway] -->|order port 9000| ME[matching-engine, two nodes]
  ME -->|replication port 9001| ME
  ME -->|witness row| PG[(PostgreSQL)]
  GW -->|history| PG
  MON[Prometheus] -->|9100 and 8080| ME & GW
```

| Service | State | How many | If all are gone |
|---|---|---|---|
| `matching-engine` | books, accounts, journal | exactly two | no trading |
| `exchange-gateway` | none that matters | one or more | members with their own line still trade |
| PostgreSQL | history, witness row | one here; with a replica in production | no history, no takeover |

## Modules of the engine

```mermaid
flowchart TB
  main[EngineMain, Config] --> ha
  main --> ops
  ha[ha: node, pipeline, replication, witness] --> net[net: order port, feeds]
  ha --> log[log: record files, snapshots]
  ha --> ring[ring: rings, cursors, idling]
  ha --> core
  net --> ring
  net --> log
  log --> core[core: matching, risk, records]
  load[load: load generator] --> net
```

`core` depends on nothing but the JDK, and not on threads, files or sockets. `ring` and `log` know nothing about trading, except that snapshots know whose state they store.

## Threads of a primary

| Thread | Reads from | Writes to | Waits for |
|---|---|---|---|
| `order-io` | connections | door ring | the network |
| `engine` | door ring | journal ring, event ring | nobody, unless a ring is full |
| `journal` | journal ring | journal file | the disk |
| `replicator` | journal file | standby | the network |
| `standby-acks` | standby | commit number | the standby |
| `publisher` | event ring | event file, private reports | the commit number |
| `feed` | event file | feeds | the network |

Each ring has one reader. Each counter has one writer. That is the complete locking plan.

## Modules of the gateway

```mermaid
flowchart TB
  api[api: controllers, tokens, problems] --> wire
  api --> store
  store[store: projection, projector] --> wire[wire: records, link to the leader, answers]
  wire --> core[core: money, candles, public book]
  store --> core
  api --> core
```
