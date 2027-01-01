# 07 State diagrams

## Task

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--task.dark.svg">
  <img alt="Task diagram" src="diagrams/state-diagrams--task.light.svg">
</picture>

`READY` has two meanings on purpose: "may start" and "may start at `available_at`". A task between two attempts is an ordinary ready task with a time in the future, so nothing has to move it when that time comes. `CANCELLED` can follow each of `BLOCKED`, `READY` and `RUNNING`.

## Run

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--run.dark.svg">
  <img alt="Run diagram" src="diagrams/state-diagrams--run.light.svg">
</picture>

## Job

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--job.dark.svg">
  <img alt="Job diagram" src="diagrams/state-diagrams--job.light.svg">
</picture>

## Shard, seen by the database

A shard is **owned** while `lease_until` lies ahead and **free** afterwards. There is no state column: time alone moves it from one to the other, and only a new owner changes the epoch. That is why a crash needs no clean-up.
