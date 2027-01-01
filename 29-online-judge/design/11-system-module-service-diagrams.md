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

`core` depends on nothing in both services. The two services share no code: the JSON of `/internal/v1` is the contract between them, and it can change on one side as long as the other side ignores fields that it does not know.

## Services

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--services.dark.svg">
  <img alt="Services diagram" src="diagrams/system-module-service-diagrams--services.light.svg">
</picture>

Connections always start at the runner. A runner needs no open port and no fixed address, can sit in another network, and can disappear at any moment without anybody having to know its name. All nodes of judge-service are equal: each may take a claim, a result or a sweep, and
row locks decide who was faster.

## Folders

| Path | Holds |
|---|---|
| `services/judge-service` | API, queue, verdicts, contests, browser page |
| `services/runner` | Agent and sandbox, launcher script, seccomp profile, hostile samples |
| `examples` | Programs that get each verdict |
| `deploy` | Compose stack and Kubernetes manifests |
| `tests` | Journey, attack script, demo, load test |
