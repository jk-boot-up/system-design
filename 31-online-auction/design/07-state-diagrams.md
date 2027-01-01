# 07 State diagrams

## Auction

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--auction.dark.svg">
  <img alt="Auction diagram" src="diagrams/state-diagrams--auction.light.svg">
</picture>

"Not started yet" is not a state. It is `OPEN` with a start in the future, so no job has to switch it on. All arrows happen under the lock of the row, and no arrow leads back.

## Settlement

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--settlement.dark.svg">
  <img alt="Settlement diagram" src="diagrams/state-diagrams--settlement.light.svg">
</picture>

## Outbox entry

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--outbox-entry.dark.svg">
  <img alt="Outbox entry diagram" src="diagrams/state-diagrams--outbox-entry.light.svg">
</picture>

`Taken` and `Waiting` are the same thing in the table: `next_attempt_at` is in the future. One column does the work of a state, a lock and a timer.
