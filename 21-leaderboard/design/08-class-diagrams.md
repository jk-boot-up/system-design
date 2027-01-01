# 08 Class diagrams

## The core, without any framework

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-core-without-any-framework.dark.svg">
  <img alt="The core, without any framework diagram" src="diagrams/class-diagrams--the-core-without-any-framework.light.svg">
</picture>

`Standing` decides the order, and everything else relies on it: the list, the merge, the neighbours. So a change of the tie rule is a change in one method, plus its twins in Redis (the order of members) and in PostgreSQL (the collation).

## Stores and services

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--stores-and-services.dark.svg">
  <img alt="Stores and services diagram" src="diagrams/class-diagrams--stores-and-services.light.svg">
</picture>

`ShardStoreContract` is one test class that runs against both implementations. The skip list shows what a sorted set does, and Redis shows that the skip list does it right.
