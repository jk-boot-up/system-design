# Classes

## judge-service

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--judge-service.dark.svg">
  <img alt="judge-service diagram" src="diagrams/class-diagrams--judge-service.light.svg">
</picture>

Everything in `core` is plain Java without Spring and without a database, which is why the tests can try thousands of random orders in a second.

## Runner

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--runner.dark.svg">
  <img alt="Runner diagram" src="diagrams/class-diagrams--runner.light.svg">
</picture>

One jar holds both halves because they share the wire format. The supervisor's half uses nothing but the JDK: the less code runs beside a hostile program, the smaller the target.
