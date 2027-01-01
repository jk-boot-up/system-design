# 06 Flow diagrams

## What a firing transaction decides for each job

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--what-a-firing-transaction-decides-for-each-job.dark.svg">
  <img alt="What a firing transaction decides for each job diagram" src="diagrams/flow-diagrams--what-a-firing-transaction-decides-for-each-job.light.svg">
</picture>

A job that is not due any more, because somebody moved or paused it, is the ordinary case of a timer that is out of date. It costs one look and nothing else.

## How an attempt ends

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--how-an-attempt-ends.dark.svg">
  <img alt="How an attempt ends diagram" src="diagrams/flow-diagrams--how-an-attempt-ends.light.svg">
</picture>

## How a node finds its share

Every three seconds: say "alive", renew, count live nodes, compare. The target is 64 divided by the live nodes, rounded up. With too many shards, give the highest-numbered ones back. With too few, take as many expired ones as are missing. Two nodes that start together settle after two rounds: the one that came
first gives back half.
