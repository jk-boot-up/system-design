# 11 System, module and service diagrams

Names are the names in the code (`services/crawler-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

One process today; the distributed layout is in [ADR 0004](adr/0004-single-process-first.md). The test site in the compose stack is a synthetic site of 30 pages so the end-to-end test is deterministic.

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

## 11.3 Key flow: one page

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--key-flow-one-page.dark.svg">
  <img alt="Key flow: one page diagram" src="diagrams/system-module-service-diagrams--key-flow-one-page.light.svg">
</picture>
