# 02 Data flow diagrams
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--data-flow-diagrams.dark.svg">
  <img alt="Data flow diagrams diagram" src="diagrams/data-flow-diagrams--data-flow-diagrams.light.svg">
</picture>
| Data | Where | Lifetime |
|---|---|---|
| metadata, status, attempts, lease, error | PostgreSQL `videos` | permanent |
| source file | blob `source/{id}` | until the video is deleted |
| HLS output | blob `hls/{id}/…` | until deleted; a rerun wipes the prefix first |
| cached playlists / segments | edge | playlists 5 min, segments 1 year (immutable) |
