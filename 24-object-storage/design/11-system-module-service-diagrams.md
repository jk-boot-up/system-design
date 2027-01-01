# System, modules, services

## The system and its surroundings

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--the-system-and-its-surroundings.dark.svg">
  <img alt="The system and its surroundings diagram" src="diagrams/system-module-service-diagrams--the-system-and-its-surroundings.light.svg">
</picture>

A content delivery network is not part of this system but nearly always stands in front of it: popular objects are read a thousand times, and an object that never changes under its version can be cached for ever.

## The modules of the gateway

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--the-modules-of-the-gateway.dark.svg">
  <img alt="The modules of the gateway diagram" src="diagrams/system-module-service-diagrams--the-modules-of-the-gateway.light.svg">
</picture>

`core` depends on nothing. All SQL is in one class, so the locks and their order can be read in one place.

## The services

| Service | State | Scales by | If it is gone |
|---|---|---|---|
| object-gateway | none | more pods; CPU and network | the others take over |
| maintenance | none; tasks are rows | more pods; disks of the nodes | damage waits, users notice nothing |
| storage-node | shards | more nodes; new data goes there | the code replaces up to two |
| PostgreSQL | all names | one primary; later split by bucket | everything stops: hence a synchronous standby |

Why two services and not one? The gateway changes often and has no state, so it can be replaced at any time. The storage node changes rarely, and each restart costs a scan. Why not more? Repair and cleaning
use the same classes and the same tables as reading and writing. A service of their own would only add a second copy of both.
