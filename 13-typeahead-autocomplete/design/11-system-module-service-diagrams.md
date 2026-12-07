# 11 System, module and service diagrams

Names are the names in the code (`services/typeahead-service`) and in `deploy/compose/compose.yaml`.

## 11.1 System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

Reads are served by the edge and by an in-memory trie; no request touches the database. Writes are counted in memory and flushed in batches ([ADR 0003](adr/0003-cache-at-the-edge-not-in-the-node.md), [ADR 0005](adr/0005-batch-counting-and-abuse.md)).

## 11.2 Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

## 11.3 Key flow: a search becomes a suggestion

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--key-flow-a-search-becomes-a-suggestion.dark.svg">
  <img alt="Key flow: a search becomes a suggestion diagram" src="diagrams/system-module-service-diagrams--key-flow-a-search-becomes-a-suggestion.light.svg">
</picture>

A new search appears after at most one flush, one rebuild and the cache lifetime ([ADR 0004](adr/0004-immutable-snapshots.md)).
