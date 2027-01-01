# 11 System, modules, services

## System

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system.dark.svg">
  <img alt="System diagram" src="diagrams/system-module-service-diagrams--system.light.svg">
</picture>

The lock service depends on nothing: no database, no broker, no name service beyond the addresses of its five nodes. Others start only after it,
so it must not wait for any of them.

## Services

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--services.dark.svg">
  <img alt="Services diagram" src="diagrams/system-module-service-diagrams--services.light.svg">
</picture>

The two are separate builds that share no code. The HTTP interface is the contract, and the smoke test checks it from the outside with `curl`.

## Modules of the node

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--modules-of-the-node.dark.svg">
  <img alt="Modules of the node diagram" src="diagrams/system-module-service-diagrams--modules-of-the-node.light.svg">
</picture>

`raft`, `table` and `core` know none of the packages above them. `table` uses only one interface from `raft`, `StateMachine`.

| Package | Lines of code, about | Tested by |
|---|---|---|
| `raft` | @L_raft@ | simulator |
| `table` | @L_table@ | unit tests, random comparison of two tables |
| `core` | @L_core@ | simulator |
| `disk` | @L_disk@ | files cut off and damaged on purpose |
| `net`, `http`, `node` | @L_rest@ | three nodes in one process, five nodes in containers |
