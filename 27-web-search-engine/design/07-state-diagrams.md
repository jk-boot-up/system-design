# States

## A segment

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-segment.dark.svg">
  <img alt="A segment diagram" src="diagrams/state-diagrams--a-segment.light.svg">
</picture>

A search that began before the merge still holds its snapshot, and with it the old segment. The file may be deleted meanwhile; on Linux and macOS its content stays readable until the last user lets go.

## A leaf

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-leaf.dark.svg">
  <img alt="A leaf diagram" src="diagrams/state-diagrams--a-leaf.light.svg">
</picture>

A leaf without any page and without the database stays "not ready": it would answer "nothing found", which is worse than no answer.

## A copy, seen from the root

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-copy-seen-from-the-root.dark.svg">
  <img alt="A copy, seen from the root diagram" src="diagrams/state-diagrams--a-copy-seen-from-the-root.light.svg">
</picture>

Slowness is not a state. It is a number, the average time multiplied by the open calls, and it fades within seconds, so a copy that has recovered is found again without anybody deciding it.
