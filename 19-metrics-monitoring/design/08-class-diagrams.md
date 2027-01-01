# 08 Class diagrams

## The store

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-store.dark.svg">
  <img alt="The store diagram" src="diagrams/class-diagrams--the-store.light.svg">
</picture>

`LabelIndex` is the one interface with two implementations. Selecting is written once and works for the growing index in memory and for the mapped file.

## Queries and rules

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--queries-and-rules.dark.svg">
  <img alt="Queries and rules diagram" src="diagrams/class-diagrams--queries-and-rules.light.svg">
</picture>

`Expr` and `Value` are sealed: when a kind of node is added, the compiler lists every `switch` that does not know it yet. `AlertRule` and the router's `Router` are told the time and never ask for it, so their tests need no waiting.
