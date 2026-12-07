# 05 Sequence diagrams
**Write with one replica down (sloppy quorum)**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams.light.svg">
</picture>
**Read with read repair**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--sequence-diagrams-2.dark.svg">
  <img alt="Sequence diagrams diagram" src="diagrams/sequence-diagrams--sequence-diagrams-2.light.svg">
</picture>
**Concurrent writes become siblings** (partition): two coordinators accept writes from the same base clock → clocks `{a:2}` and `{b:2}` are incomparable → both kept; the read returns both with a `context`; the client merges and writes with that context, which dominates both and collapses them.
