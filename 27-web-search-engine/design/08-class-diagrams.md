# Classes

## The index

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-index.dark.svg">
  <img alt="The index diagram" src="diagrams/class-diagrams--the-index.light.svg">
</picture>

## Searching, and the way through the network

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--searching-and-the-way-through-the-network.dark.svg">
  <img alt="Searching, and the way through the network diagram" src="diagrams/class-diagrams--searching-and-the-way-through-the-network.light.svg">
</picture>

`RootService` decides what to ask, `Fanout` decides whom and how long to wait, and `LeafClient` only sends. Because of this split the rules for second calls can be tested without a network.

Everything in `core` is plain Java without Spring: it knows neither HTTP nor a database. `Fanout` gets its clock and its timers from outside, so the tests let time stand still and move it by hand.
