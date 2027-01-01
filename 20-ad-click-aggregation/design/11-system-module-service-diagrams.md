# 11 System, module and service diagrams

## System

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system.dark.svg">
  <img alt="System diagram" src="diagrams/system-module-service-diagrams--system.light.svg">
</picture>

The ad server and the pages are outside. The only thing that ties them to this system is the secret that signs the links.

## Services

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--services.dark.svg">
  <img alt="Services diagram" src="diagrams/system-module-service-diagrams--services.light.svg">
</picture>

| Service | Owns | Fails without | Keeps working without |
|---|---|---|---|
| click-collector | the format of `clicks.raw`, the spill file | – | Kafka (web clicks go to the disk), PostgreSQL, the aggregator |
| click-aggregator | all tables, `ad-splits` | Kafka, PostgreSQL: it waits | the collector, the report API |
| report-api | nothing; its database role can only read | PostgreSQL | everything else; numbers then only get older |

## Modules of the aggregator

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--modules-of-the-aggregator.dark.svg">
  <img alt="Modules of the aggregator diagram" src="diagrams/system-module-service-diagrams--modules-of-the-aggregator.light.svg">
</picture>

The arrows all end in `core`, and `core` depends on nothing but the Java library.
