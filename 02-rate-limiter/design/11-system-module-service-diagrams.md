# 11 System, module and service diagrams

Names are the names in the code (`services/ratelimit-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

One service and one store. The only dependency on the request path is Redis; the fallback keeps decisions flowing when it is unreachable, and each rule chooses fail-open or fail-closed ([ADR 0004](adr/0004-failure-policy.md)).

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

`algo` holds both algorithms twice, in memory and as Redis Lua scripts, behind one interface. A single 15-scenario conformance suite runs against both ([ADR 0001](adr/0001-algorithms.md), [ADR 0002](adr/0002-redis-lua-and-time.md)).

## 11.3 Key flow: a decision

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--key-flow-a-decision.dark.svg">
  <img alt="Key flow: a decision diagram" src="diagrams/system-module-service-diagrams--key-flow-a-decision.light.svg">
</picture>

Time is read inside the script so that callers with different clocks cannot disagree about a window.
