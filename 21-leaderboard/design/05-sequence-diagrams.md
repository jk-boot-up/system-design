# 05 Sequence diagrams

## A score is handed in

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-score-is-handed-in.dark.svg">
  <img alt="A score is handed in diagram" src="diagrams/sequence-diagrams--a-score-is-handed-in.light.svg">
</picture>

The lock on the player's row makes two copies of one request wait for each other. The later one then finds the submission of the earlier one and answers 200. Other players are never blocked.

## The service dies after the commit

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-service-dies-after-the-commit.dark.svg">
  <img alt="The service dies after the commit diagram" src="diagrams/sequence-diagrams--the-service-dies-after-the-commit.light.svg">
</picture>

## Exact rank and neighbours

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--exact-rank-and-neighbours.dark.svg">
  <img alt="Exact rank and neighbours diagram" src="diagrams/sequence-diagrams--exact-rank-and-neighbours.light.svg">
</picture>

Two rounds, whatever the number of shards. The answer is as slow as the slowest shard.

## Redis comes back empty

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--redis-comes-back-empty.dark.svg">
  <img alt="Redis comes back empty diagram" src="diagrams/sequence-diagrams--redis-comes-back-empty.light.svg">
</picture>

## A board is closed

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-board-is-closed.dark.svg">
  <img alt="A board is closed diagram" src="diagrams/sequence-diagrams--a-board-is-closed.light.svg">
</picture>
