# 11 System, modules and services

## The system and its neighbours

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--the-system-and-its-neighbours.dark.svg">
  <img alt="The system and its neighbours diagram" src="diagrams/system-module-service-diagrams--the-system-and-its-neighbours.light.svg">
</picture>

## The packages of metrics-server

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--the-packages-of-metrics-server.dark.svg">
  <img alt="The packages of metrics-server diagram" src="diagrams/system-module-service-diagrams--the-packages-of-metrics-server.light.svg">
</picture>

Arrows point from user to used, and there is no circle. Everything from `query` downwards needs only the JDK. `rules` and `server` also need Jackson.

| Package | Task | Largest class |
|---|---|---|
| `model` | labels, matchers, points, stale marker | `Labels` |
| `chunk` | bits | `XorChunk` |
| `index` | posting lists | `LabelIndex` |
| `wal` | log and its encoding | `Wal` |
| `storage` | head, blocks, coarse copies, merging | `Tsdb`, `Head` |
| `query` | language and evaluation | `Engine` |
| `scrape` | text format, schedule | `Scraper` |
| `rules` | recording, alerts, reports | `AlertRule`, `RuleEngine` |
| `server` | HTTP, configuration, own metrics, start and stop | `HttpApi`, `Main` |

## Threads

| Thread | Number | Waits for |
|---|---|---|
| scraping | one virtual thread a target | its next turn, the network |
| requests | one virtual thread a request | the network, one of four places for queries |
| timers | 3 | log, maintenance, rules |

## The services

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--the-services.dark.svg">
  <img alt="The services diagram" src="diagrams/system-module-service-diagrams--the-services.light.svg">
</picture>

Each service is a build of its own and can be released alone. They share no code, only the messages of document 10.
