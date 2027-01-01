# State diagrams

## A worker number
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-worker-number.dark.svg">
  <img alt="A worker number diagram" src="diagrams/state-diagrams--a-worker-number.light.svg">
</picture>

"Expired" is not written down anywhere. It only means that `reserved_until` is in the past. The old holder may still come back, if nobody was faster: the unchanged
epoch proves that no other process has used the number.

## The window inside a node
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--the-window-inside-a-node.dark.svg">
  <img alt="The window inside a node diagram" src="diagrams/state-diagrams--the-window-inside-a-node.light.svg">
</picture>

A sealed window never opens again; the node makes a new object for a new number. If the same object were reused, a thread that had read the old last tick could succeed with its
compare-and-set after the number was given back and taken again.

## A range
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-range.dark.svg">
  <img alt="A range diagram" src="diagrams/state-diagrams--a-range.light.svg">
</picture>
