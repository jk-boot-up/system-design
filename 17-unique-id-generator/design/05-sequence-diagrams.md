# Sequence diagrams

## A call for 100 identifiers
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-call-for-100-identifiers.dark.svg">
  <img alt="A call for 100 identifiers diagram" src="diagrams/sequence-diagrams--a-call-for-100-identifiers.light.svg">
</picture>

If another thread was faster, the compare-and-set fails and `take` starts again with the new last tick.

## A node starts, works and ends
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-node-starts-works-and-ends.dark.svg">
  <img alt="A node starts, works and ends diagram" src="diagrams/sequence-diagrams--a-node-starts-works-and-ends.light.svg">
</picture>

Sealing comes before releasing. The other order would leave a moment in which the number is free and still in use.

## A frozen node meets its successor
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-frozen-node-meets-its-successor.dark.svg">
  <img alt="A frozen node meets its successor diagram" src="diagrams/sequence-diagrams--a-frozen-node-meets-its-successor.light.svg">
</picture>

The sleeping node cannot notice that it slept. It does not have to: the time in its next identifier lies behind the end of its window, and that comparison is all it needs.

## A range runs low
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-range-runs-low.dark.svg">
  <img alt="A range runs low diagram" src="diagrams/sequence-diagrams--a-range-runs-low.light.svg">
</picture>

The jump from 1000 to 2001 is real: another node had taken 1001 to 2000 in the meantime.
