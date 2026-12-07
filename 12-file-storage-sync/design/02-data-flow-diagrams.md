# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
| Data | Where | Notes |
|---|---|---|
| accounts (change counter, usage) | PostgreSQL | the row lock orders one user's commits |
| chunks (hash, size, refs) / owner_chunks (user, hash) | PostgreSQL | owner_chunks is the proof of possession (N1) |
| files, versions (manifest = ordered hashes; GIN index on hashes), changes | PostgreSQL | last 20 versions kept; journal is gap-free per user |
| chunk bytes | object storage `chunks/ab/<hash>` | immutable, shared across files, versions and users |
