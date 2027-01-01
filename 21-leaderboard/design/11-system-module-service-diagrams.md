# 11 System, module and service diagrams

## System diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system-diagram.dark.svg">
  <img alt="System diagram diagram" src="diagrams/system-module-service-diagrams--system-diagram.light.svg">
</picture>

The edge is not part of the local stack: clients talk to the nodes directly.

## Module diagram

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--module-diagram.dark.svg">
  <img alt="Module diagram diagram" src="diagrams/system-module-service-diagrams--module-diagram.light.svg">
</picture>

`core` imports nothing but the JDK. The arrows never point back.

## Jobs inside every node

| Job | How often | How the nodes stay out of each other's way |
|---|---|---|
| `Projector` | 200 ms | `FOR UPDATE SKIP LOCKED`: each row has one taker |
| `Rebuilder` | 1 s | advisory lock, held by the transaction |
| `BoardCloser` | 10 s | row lock on the board, skipped by others |
| Summaries | 5 s | not at all: each node wants its own copy |

There is no leader and no scheduler outside. A node that dies releases its locks with its database connection.
