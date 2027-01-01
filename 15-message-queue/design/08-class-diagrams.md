# 08 Classes

The parts that decide something (`ControllerState`, `ConsumerGroup`, `StickyAssignor`, `Placement`) know neither time nor network. The clock comes in as an argument. That is why a test can
run years of crashes through them in a second.

## The log

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-log.dark.svg">
  <img alt="The log diagram" src="diagrams/class-diagrams--the-log.light.svg">
</picture>

## A broker

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--a-broker.dark.svg">
  <img alt="A broker diagram" src="diagrams/class-diagrams--a-broker.light.svg">
</picture>

## The controller

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/class-diagrams--the-controller.dark.svg">
  <img alt="The controller diagram" src="diagrams/class-diagrams--the-controller.light.svg">
</picture>
