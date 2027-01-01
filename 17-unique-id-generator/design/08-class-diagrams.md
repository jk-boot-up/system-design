# Class diagrams

## Core, without a framework
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--core-without-a-framework.dark.svg">
  <img alt="Core, without a framework diagram" src="diagrams/class-diagrams--core-without-a-framework.light.svg">
</picture>

The core knows no clock of its own. It gets the time through an interface, so a test can set it back by five seconds.

## Lease, series and HTTP
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--lease-series-and-http.dark.svg">
  <img alt="Lease, series and HTTP diagram" src="diagrams/class-diagrams--lease-series-and-http.light.svg">
</picture>

`LeaseKeeper` decides and `LeaseRunner` keeps time. Because of this split the simulation can call `tick()` whenever it likes, without a thread and without waiting.
