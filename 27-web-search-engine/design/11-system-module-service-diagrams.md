# System, modules, services

## In its surroundings

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--in-its-surroundings.dark.svg">
  <img alt="In its surroundings diagram" src="diagrams/system-module-service-diagrams--in-its-surroundings.light.svg">
</picture>

The crawler is not part of this system. Here its place is taken by a generator that invents 20 000 pages with a fixed seed.

## Services

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--services.dark.svg">
  <img alt="Services diagram" src="diagrams/system-module-service-diagrams--services.light.svg">
</picture>

## Packages of `search-service`

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--packages-of-search-service.dark.svg">
  <img alt="Packages of `search-service` diagram" src="diagrams/system-module-service-diagrams--packages-of-search-service.light.svg">
</picture>

Arrows point only downwards. `core` can be taken out and used in a program without Spring, which is what the benchmark does.

| Package | Its one job |
|---|---|
| `core.text` | text to terms, fingerprints |
| `core.index` | segments, merging, commits |
| `core.query` | parsing, BM25, pruned and strict search |
| `core.rank`, `core.spell`, `core.snippet` | PageRank, close words, the lines below a title |
| `store` | everything that is SQL |
| `leaf`, `root`, `builder` | the three roles |
