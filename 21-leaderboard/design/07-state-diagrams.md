# 07 State diagrams

## A submission

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-submission.dark.svg">
  <img alt="A submission diagram" src="diagrams/state-diagrams--a-submission.light.svg">
</picture>

There is no way back from RANKED. A score that turns out to be false later is handled by banning the player, which removes all their results from the open boards at once.

## A shard

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-shard.dark.svg">
  <img alt="A shard diagram" src="diagrams/state-diagrams--a-shard.light.svg">
</picture>

Only Warm answers reads. Cold and Loading already take writes, which is safe because every write only raises a player.

## A board

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-board.dark.svg">
  <img alt="A board diagram" src="diagrams/state-diagrams--a-board.light.svg">
</picture>

`Open` and `Grace` are not stored anywhere. They follow from the clock and the name of the board. Only `Closed` is a fact in the database, because it must happen once.
