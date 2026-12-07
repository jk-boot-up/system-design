# 11 System, module and service diagrams

Names are the names in the code (`services/ride-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

Trips and offers are durable truth; positions are ephemeral and rebuilt by the next heartbeat ([ADR 0003](adr/0003-redis-positions-ephemeral.md)). The database, not the application, enforces that a driver has one live trip ([ADR 0002](adr/0002-database-enforces-exclusivity.md)).

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

`GeoIndex` works over a pluggable directory, so the unit tests compare it to brute force on in-memory data in three regions, including Fiji across the date line.

## 11.3 Trip states

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--trip-states.dark.svg">
  <img alt="Trip states diagram" src="diagrams/system-module-service-diagrams--trip-states.light.svg">
</picture>
