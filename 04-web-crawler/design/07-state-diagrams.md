# 07 State diagrams
**A crawl**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams.light.svg">
</picture>
**A URL**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--state-diagrams-2.dark.svg">
  <img alt="State diagrams diagram" src="diagrams/state-diagrams--state-diagrams-2.light.svg">
</picture>
**A host**: `Ready` (readyAt ≤ now, queue non-empty) → `Leased` (one request) → `Cooling` (readyAt in the future) → `Ready`; empty queue → absent from the heap.
