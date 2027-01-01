# 05 Sequence diagrams

## A click on a web page

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-click-on-a-web-page.dark.svg">
  <img alt="A click on a web page diagram" src="diagrams/sequence-diagrams--a-click-on-a-web-page.light.svg">
</picture>

## A worker dies between the commit and anything else

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-worker-dies-between-the-commit-and-anything-el.dark.svg">
  <img alt="A worker dies between the commit and anything else diagram" src="diagrams/sequence-diagrams--a-worker-dies-between-the-commit-and-anything-el.light.svg">
</picture>

The same picture with the position in a second transaction would lose the race: the counts are saved, the position is not, and worker 2 starts at 900 again. The test
`withTheCountsAndThePositionInTwoTransactionsTheSameCrashCountsTwice` shows it.

## The old owner wakes up

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--the-old-owner-wakes-up.dark.svg">
  <img alt="The old owner wakes up diagram" src="diagrams/sequence-diagrams--the-old-owner-wakes-up.light.svg">
</picture>

## Kafka cannot be reached

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--kafka-cannot-be-reached.dark.svg">
  <img alt="Kafka cannot be reached diagram" src="diagrams/sequence-diagrams--kafka-cannot-be-reached.light.svg">
</picture>

A browser does not try again, so the collector must. An app gateway can try again, so it is told to: a buffer at the sender is better than one more buffer in the middle.

## A replay

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/sequence-diagrams--a-replay.dark.svg">
  <img alt="A replay diagram" src="diagrams/sequence-diagrams--a-replay.light.svg">
</picture>
