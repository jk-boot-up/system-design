# 11 System, module and service diagrams

Names are the names in the code (`services/feed-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

PostgreSQL is the source of truth, Redis a cache that can be rebuilt from it ([ADR 0002](adr/0002-redis-is-a-cache.md)). Each node has a unique `feed.node-id` for [Snowflake ids](adr/0003-snowflake-ids.md).

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

## 11.3 Key flow: post and read (hybrid fan-out)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--key-flow-post-and-read-hybrid-fan-out.dark.svg">
  <img alt="Key flow: post and read (hybrid fan-out) diagram" src="diagrams/system-module-service-diagrams--key-flow-post-and-read-hybrid-fan-out.light.svg">
</picture>

Push goes only to timelines that already exist, so inactive users cost nothing ([ADR 0004](adr/0004-skip-inactive-users.md)); celebrities are pulled at read time ([ADR 0001](adr/0001-hybrid-fanout.md)). Pagination uses a cursor of Snowflake ids.
