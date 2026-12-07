# 05 Sequence diagrams
**Keystroke**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams.light.svg">
</picture>
**Learning**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams-2.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams-2.light.svg">
</picture>
**Blocking**: `POST /admin/blocked {term}` → stored; `POST /admin/rebuild` (or the next cycle ≤ 30 s) drops queries containing it; edges stop serving it after at most max-age + stale (≈ 90 s).
