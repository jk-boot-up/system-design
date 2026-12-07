# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
**Read** reverses it: coordinator asks all N replicas, takes the first R answers, merges by vector clock, writes the winner back to any replica that was behind (read repair), returns siblings if versions are concurrent.
| Data | Where | Lifetime |
|---|---|---|
| value + vector clock + expiry (`Versioned`) | `LocalStore` of each replica (memory, ADR 0005) | until TTL; purged by `Maintenance` |
| tombstone | same | kept so a delete beats a stale copy, purged after TTL |
| hint (key, version, target node) | stand-in's `HintStore`, bounded to 100 000 | until delivered or dropped |
| paste JSON `{content, language, deleteTokenHash, createdAt}` | in the store under `paste:{id}` | the paste's expiry |
