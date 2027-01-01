# States

## A submission

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-submission.dark.svg">
  <img alt="A submission diagram" src="diagrams/state-diagrams--a-submission.light.svg">
</picture>

`FINISHED` and "has a verdict" are the same thing; a check constraint in the table says so. `COMPILING` is only for people to look at: it is written after the claim, in a transaction of its own, so that a claim never waits for a submission row.

## A task

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-task.dark.svg">
  <img alt="A task diagram" src="diagrams/state-diagrams--a-task.light.svg">
</picture>

A task that goes back keeps its old start tag, so it is among the next to run: its owner has waited long enough.

## The sandbox

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--the-sandbox.dark.svg">
  <img alt="The sandbox diagram" src="diagrams/state-diagrams--the-sandbox.light.svg">
</picture>

Both exits are deliberate. A sandbox that cannot prove that it is closed or clean must not take another program. The restart policy brings back a fresh container.
