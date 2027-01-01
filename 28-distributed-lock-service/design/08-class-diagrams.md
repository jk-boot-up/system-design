# 08 Classes

## The core, without input and output

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-core-without-input-and-output.dark.svg">
  <img alt="The core, without input and output diagram" src="diagrams/class-diagrams--the-core-without-input-and-output.light.svg">
</picture>

Time comes in as an argument and random numbers through the constructor. Nothing in this picture can tell whether it runs in a real node or in the
simulator.

## The two worlds around it

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-two-worlds-around-it.dark.svg">
  <img alt="The two worlds around it diagram" src="diagrams/class-diagrams--the-two-worlds-around-it.light.svg">
</picture>

## The client library

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-client-library.dark.svg">
  <img alt="The client library diagram" src="diagrams/class-diagrams--the-client-library.light.svg">
</picture>

`acquire` returns an `Optional`, not an exception, when the lock did not become free: that is an everyday result. A lost session is an exception, because
everything the caller believes is wrong from then on.
