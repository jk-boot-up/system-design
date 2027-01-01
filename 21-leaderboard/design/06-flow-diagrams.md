# 06 Flow diagrams

## What happens to a score

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--what-happens-to-a-score.dark.svg">
  <img alt="What happens to a score diagram" src="diagrams/flow-diagrams--what-happens-to-a-score.light.svg">
</picture>

The question "handed in before?" comes ahead of "banned?" and "newest?". A retry of an accepted score must get the answer it missed, whatever has happened since.

## How a rank is found

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--how-a-rank-is-found.dark.svg">
  <img alt="How a rank is found diagram" src="diagrams/flow-diagrams--how-a-rank-is-found.light.svg">
</picture>

The estimate is made first because it costs no call. Only when it says that the player is near the top, where a wrong number would be noticed, are the shards asked. In the fallback the four places protect the scores: counting is the one slow query of the system, and it must not take all the connections that the write side needs.

## Finding a place in the skip list

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--finding-a-place-in-the-skip-list.dark.svg">
  <img alt="Finding a place in the skip list diagram" src="diagrams/flow-diagrams--finding-a-place-in-the-skip-list.light.svg">
</picture>

The walk goes right while the next player is still ahead, and down when they are not. It never goes back. With one node in four climbing to the next lane, a list of a million has about ten lanes and a walk takes a few dozen steps.
