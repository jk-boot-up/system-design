# System, modules, services

## From far away

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--from-far-away.dark.svg">
  <img alt="From far away diagram" src="diagrams/system-module-service-diagrams--from-far-away.light.svg">
</picture>

## Services

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--services.dark.svg">
  <img alt="Services diagram" src="diagrams/system-module-service-diagrams--services.light.svg">
</picture>

| Service | State | How many | If all are gone |
|---|---|---|---|
| `matching-engine` | books, accounts, journal | exactly two | no trading |
| `exchange-gateway` | none that matters | one or more | members with their own line still trade |
| PostgreSQL | history, witness row | one here; with a replica in production | no history, no takeover |

## Modules of the engine

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--modules-of-the-engine.dark.svg">
  <img alt="Modules of the engine diagram" src="diagrams/system-module-service-diagrams--modules-of-the-engine.light.svg">
</picture>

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

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--modules-of-the-gateway.dark.svg">
  <img alt="Modules of the gateway diagram" src="diagrams/system-module-service-diagrams--modules-of-the-gateway.light.svg">
</picture>
