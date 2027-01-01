# 08 Class diagrams

## The core of the aggregator

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-core-of-the-aggregator.dark.svg">
  <img alt="The core of the aggregator diagram" src="diagrams/class-diagrams--the-core-of-the-aggregator.light.svg">
</picture>

`Adjudicator` is used by the stream and by the replay. That is the most important line of the picture: with two versions of the rules nobody could say whether a difference is a
late click or a bug.

Nothing in the package `core` knows Kafka, PostgreSQL or a clock. Time comes in with the records. So a test can run thirty minutes of traffic with random crashes in a fraction of a second.

## Around the core

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--around-the-core.dark.svg">
  <img alt="Around the core diagram" src="diagrams/class-diagrams--around-the-core.light.svg">
</picture>

`Checkpoints` is an interface for one reason: the tests put a store in its place that commits and then "kills" the process.
