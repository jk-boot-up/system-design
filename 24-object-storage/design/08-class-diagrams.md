# Classes

## The gateway

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-gateway.dark.svg">
  <img alt="The gateway diagram" src="diagrams/class-diagrams--the-gateway.light.svg">
</picture>

The package `core` holds plain Java without any framework: `GaloisField`, `ReedSolomon`, `Placement`, `Lister`, `SigV4`, `MemoryBudget`, `DurabilityModel`. These classes have no clock and no network, so
their tests run in milliseconds and can try every case. `ShardStore` is an interface for one reason: the tests put nodes behind it that die, slow down and damage data on command.

## The storage node

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-storage-node.dark.svg">
  <img alt="The storage node diagram" src="diagrams/class-diagrams--the-storage-node.light.svg">
</picture>

`VolumeStore` owns the index and all rules; `Volume` is one open file; `StorageNode` translates HTTP.
