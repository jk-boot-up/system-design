# 06 Flow diagrams

## What happens to a sample

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--what-happens-to-a-sample.dark.svg">
  <img alt="What happens to a sample diagram" src="diagrams/flow-diagrams--what-happens-to-a-sample.light.svg">
</picture>

Only the first question refuses the whole batch: a time so far off means that the sender's clock is wrong, and then none of its samples can be trusted.

## How series are selected

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--how-series-are-selected.dark.svg">
  <img alt="How series are selected diagram" src="diagrams/flow-diagrams--how-series-are-selected.light.svg">
</picture>

A series without the label `env` fits `env!="prod"`. No posting list names the series that do *not* have a label, so this case is solved by subtraction.

## Which blocks answer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--which-blocks-answer.dark.svg">
  <img alt="Which blocks answer diagram" src="diagrams/flow-diagrams--which-blocks-answer.light.svg">
</picture>

## Is a message due?

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--is-a-message-due.dark.svg">
  <img alt="Is a message due? diagram" src="diagrams/flow-diagrams--is-a-message-due.light.svg">
</picture>

News is an alert that was not in the last delivered message, or the end of one that was.
