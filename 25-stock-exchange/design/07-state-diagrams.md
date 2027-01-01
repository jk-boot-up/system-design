# States

## An order

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--an-order.dark.svg">
  <img alt="An order diagram" src="diagrams/state-diagrams--an-order.light.svg">
</picture>

`Filled` and `Cancelled` are final. There is no state "pending": a member either has no answer yet, or a final answer about what happened at that moment. A cancel that
arrives after the last fill is refused with `UNKNOWN_ORDER`; the gateway then answers with the filled order from the history.

## A node

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-node.dark.svg">
  <img alt="A node diagram" src="diagrams/state-diagrams--a-node.light.svg">
</picture>

There is no arrow from `PRIMARY` back to `STANDBY`. A node that lost its place has state in memory that may contain commands nobody confirmed. Ending the process and reading the disk again
is the same code as any other start, so it is well tested.

## The seat at the witness

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--the-seat-at-the-witness.dark.svg">
  <img alt="The seat at the witness diagram" src="diagrams/state-diagrams--the-seat-at-the-witness.light.svg">
</picture>

## An instrument

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--an-instrument.dark.svg">
  <img alt="An instrument diagram" src="diagrams/state-diagrams--an-instrument.light.svg">
</picture>
