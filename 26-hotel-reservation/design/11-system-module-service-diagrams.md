# System, modules and services

## System

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system.dark.svg">
  <img alt="System diagram" src="diagrams/system-module-service-diagrams--system.light.svg">
</picture>

## Services

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--services.dark.svg">
  <img alt="Services diagram" src="diagrams/system-module-service-diagrams--services.light.svg">
</picture>

## Modules of the reservation service

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--modules-of-the-reservation-service.dark.svg">
  <img alt="Modules of the reservation service diagram" src="diagrams/system-module-service-diagrams--modules-of-the-reservation-service.light.svg">
</picture>

| Module | May | May not |
|---|---|---|
| `core` | Use the JDK | Know Spring, SQL or HTTP |
| `inventory` | Take and move rooms | Open transactions; the caller owns them |
| `store` | Hold the SQL for everything but taking rooms | Decide |
| `search` | Read counters, delete cache entries | Change a counter |
| `lab` | Race on its own tables | Touch `room_nights` |

`booking` uses `search` for one thing only: to delete the nights it has changed. If search became its own service, this call would become an event.
