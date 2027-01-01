# System, module and service diagrams

## System
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system.dark.svg">
  <img alt="System diagram" src="diagrams/system-module-service-diagrams--system.light.svg">
</picture>

## Modules
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--modules.dark.svg">
  <img alt="Modules diagram" src="diagrams/system-module-service-diagrams--modules.light.svg">
</picture>

`core` depends on nothing but the JDK. The arrows only point downwards.

## Service
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--service.dark.svg">
  <img alt="Service diagram" src="diagrams/system-module-service-diagrams--service.light.svg">
</picture>

## Folder
| Path | Content |
|---|---|
| `services/id-service/src/main` | The service |
| `services/id-service/src/test` | Unit, simulation, HTTP and container tests |
| `services/id-service/src/bench` | JMH micro-benchmark and the index benchmark |
| `deploy/compose`, `deploy/k8s` | Local stack and Kubernetes |
| `tests/e2e`, `tests/performance` | Smoke test, demonstration, load test, results |
