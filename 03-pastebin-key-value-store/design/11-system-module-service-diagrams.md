# 11 System, module and service diagrams

Names are the names in the code (`services/kv-node`, `services/paste-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

Every node knows the whole ring from configuration and can coordinate any request. Replication factor is 3. There is no metadata service and no proxy tier ([ADR 0001](adr/0001-dynamo-style.md), [ADR 0006](adr/0006-static-membership.md)).

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

`core` knows nothing about HTTP; the failure-injection tests drive it directly.

## 11.3 Key flow: a write while one replica is down

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--key-flow-a-write-while-one-replica-is-down.dark.svg">
  <img alt="Key flow: a write while one replica is down diagram" src="diagrams/system-module-service-diagrams--key-flow-a-write-while-one-replica-is-down.light.svg">
</picture>
