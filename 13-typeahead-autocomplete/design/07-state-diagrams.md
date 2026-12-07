# 07 State diagrams
**A node's trie**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams.light.svg">
</picture>
**A query's life**: `Unseen` → `Counted` (score below 3, not suggested) → `Suggested` (aged score ≥ 3 and not blocked) → `Fading` (score halves every 7 days) → `Dropped` (below the minimum, left out of the next build). `Blocked` is reachable from any state and wins.
**A cached suggestion at the edge**: `Fresh` (≤ 30 s) → `Stale` (served while one background request revalidates, ≤ 60 s) → `Expired`; a conditional request on a matching ETag costs a 304.
