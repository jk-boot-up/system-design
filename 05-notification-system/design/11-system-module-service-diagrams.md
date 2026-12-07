# 11 System, module and service diagrams

Names are the names in the code (`services/notification-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

The database is the queue ([ADR 0001](adr/0001-postgres-outbox-queue.md)); providers are simulated and only log ([ADR 0005](adr/0005-simulated-providers.md)). `notify.dispatcher-enabled=false` makes an API-only pod.

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

## 11.3 Notification states

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--notification-states.dark.svg">
  <img alt="Notification states diagram" src="diagrams/system-module-service-diagrams--notification-states.light.svg">
</picture>
