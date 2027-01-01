# 08 Class diagrams

## Firing

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--firing.dark.svg">
  <img alt="Firing diagram" src="diagrams/class-diagrams--firing.light.svg">
</picture>

## Deciding

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--deciding.dark.svg">
  <img alt="Deciding diagram" src="diagrams/class-diagrams--deciding.light.svg">
</picture>

`core` has no import from Spring or JDBC. It gets time and randomness as arguments. `store` has all the SQL and all transactions. `node` has the threads. `api` has HTTP. Each may use the ones before it, never the ones after. `FireStore` calls `MisfirePlanner` inside its transaction; that one line joins the two diagrams.

## The worker

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-worker.dark.svg">
  <img alt="The worker diagram" src="diagrams/class-diagrams--the-worker.light.svg">
</picture>

The interface `Scheduler` exists for the tests: a scheduler made of lists that loses answers and takes leases away on command.
