# 08 Class diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--class-diagrams.dark.svg">
  <img alt="Class diagrams diagram" src="diagrams/class-diagrams--class-diagrams.light.svg">
</picture>
`KvController` is the client API (`/api/v1/kv/{key}`), `InternalController` the replica API (`/internal/v1`, token-guarded), `Maintenance` the scheduled jobs (hint delivery every 2 s, purge). `paste-service`: `PasteController` → `PasteService` → `KvClient` (interface) ← `HttpKvClient` (tries nodes in turn).
Core classes are plain Java with no Spring: the whole replication logic is tested in process with fake peers and failure injection (22 tests), then again over HTTP with three real nodes (8 tests).
