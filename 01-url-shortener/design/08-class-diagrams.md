# 08 Class diagrams
**url-service**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
**redirect-service**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams-2.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams-2.light.svg">
</picture>
**click-analytics**: `ClickConsumer` (Kafka batch listener) → `ClickAggregator` (folds a batch into key/day counts) → `ClickRepository` (upsert); `StatsController` reads. Interfaces at the seams (`LinkCache`, `LinkSource`, `ClickSink`, `CacheInvalidator`) are what the unit tests replace with fakes.
