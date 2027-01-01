# 06 Decisions, step by step

## A batch arrives at a broker

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--a-batch-arrives-at-a-broker.dark.svg">
  <img alt="A batch arrives at a broker diagram" src="diagrams/flow-diagrams--a-batch-arrives-at-a-broker.light.svg">
</picture>

All checks that can refuse come before the append, so a refused batch leaves no trace. The one exception is the last question: there the batch is already in the log. The producer repeats it, and the
sequence number makes the repetition harmless. A duplicate waits for the high watermark like a new batch, because "I have seen this" does not mean "all have it".

## The high watermark moves

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--the-high-watermark-moves.dark.svg">
  <img alt="The high watermark moves diagram" src="diagrams/flow-diagrams--the-high-watermark-moves.light.svg">
</picture>

## A follower asks its leader

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--a-follower-asks-its-leader.dark.svg">
  <img alt="A follower asks its leader diagram" src="diagrams/flow-diagrams--a-follower-asks-its-leader.light.svg">
</picture>

## A broker falls silent

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--a-broker-falls-silent.dark.svg">
  <img alt="A broker falls silent diagram" src="diagrams/flow-diagrams--a-broker-falls-silent.light.svg">
</picture>
