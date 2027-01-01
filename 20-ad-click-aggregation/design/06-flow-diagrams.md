# 06 Flow diagrams

## The verdict on one click

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--the-verdict-on-one-click.dark.svg">
  <img alt="The verdict on one click diagram" src="diagrams/flow-diagrams--the-verdict-on-one-click.light.svg">
</picture>

The counts for device and address are raised before any rule can end the decision. If a crawler's clicks were counted only sometimes, the verdict on the next click would depend on
the order of the rules, and a recount with a new order would change old results.

LATE is last on purpose. A bad click that is also late is reported with the real reason, so a replay does not suddenly "find" it.

## The loop of a worker

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--the-loop-of-a-worker.dark.svg">
  <img alt="The loop of a worker diagram" src="diagrams/flow-diagrams--the-loop-of-a-worker.light.svg">
</picture>

## Is a replay published?

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--is-a-replay-published.dark.svg">
  <img alt="Is a replay published? diagram" src="diagrams/flow-diagrams--is-a-replay-published.light.svg">
</picture>
