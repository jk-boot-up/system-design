# Classes

## The core: no thread, no clock, no file

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-core-no-thread-no-clock-no-file.dark.svg">
  <img alt="The core: no thread, no clock, no file diagram" src="diagrams/class-diagrams--the-core-no-thread-no-clock-no-file.light.svg">
</picture>

## Around the core

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--around-the-core.dark.svg">
  <img alt="Around the core diagram" src="diagrams/class-diagrams--around-the-core.light.svg">
</picture>

## The gateway

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-gateway.dark.svg">
  <img alt="The gateway diagram" src="diagrams/class-diagrams--the-gateway.light.svg">
</picture>

The gateway repeats the byte layout in its own class `Wire` instead of sharing a library with the engine. The layout is a contract like an HTTP interface, and two services
that share code must be released together.
