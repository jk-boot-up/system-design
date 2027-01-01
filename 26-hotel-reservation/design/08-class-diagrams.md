# Classes

## The core, without any framework

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-core-without-any-framework.dark.svg">
  <img alt="The core, without any framework diagram" src="diagrams/class-diagrams--the-core-without-any-framework.light.svg">
</picture>

## The service around it

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-service-around-it.dark.svg">
  <img alt="The service around it diagram" src="diagrams/class-diagrams--the-service-around-it.light.svg">
</picture>

`Payments.settle` is the unusual one: it does not ask, it *ends* the question. `NightCounters` is made twice, once for the real nights and once for the laboratory. `Clock` is
injected everywhere, so tests move ten minutes or a night in no time.
