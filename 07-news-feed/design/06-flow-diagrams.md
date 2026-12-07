# 06 Flow diagrams
**Push or pull for a post**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams.light.svg">
</picture>
**Page of the feed**
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--flow-diagrams-2.dark.svg">
  <img alt="Flow diagrams diagram" src="diagrams/flow-diagrams--flow-diagrams-2.light.svg">
</picture>
Because the cursor is an id and ids sort by time, a page boundary can never skip or repeat a post, even while new posts arrive (tested: "pagination loses nothing").
**Id generation**: `41 bits ms | 10 bits node | 12 bits sequence`; same millisecond → sequence + 1; sequence exhausted → wait for the next millisecond; the clock steps back ≤ 5 ms → wait, more → refuse.
