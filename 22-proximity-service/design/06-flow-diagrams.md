# Flows

## How the index finds the nearest places

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--how-the-index-finds-the-nearest-places.dark.svg">
  <img alt="How the index finds the nearest places diagram" src="diagrams/flow-diagrams--how-the-index-finds-the-nearest-places.light.svg">
</picture>

It is right to stop at the first question: everything inside a finished circle is known, so a place outside it cannot be nearer than those inside. Doubling costs little, because all circles before
the last have together a third of its area: 1/4 + 1/16 + 1/64 + … = 1/3.

## How a circle is covered with cells

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--how-a-circle-is-covered-with-cells.dark.svg">
  <img alt="How a circle is covered with cells diagram" src="diagrams/flow-diagrams--how-a-circle-is-covered-with-cells.light.svg">
</picture>

A cell that lies completely inside is not divided: its parts would find the same places with more lookups. The largest cell is divided before the smaller ones, because it has the most to gain.

## What happens to a position

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--what-happens-to-a-position.dark.svg">
  <img alt="What happens to a position diagram" src="diagrams/flow-diagrams--what-happens-to-a-position.light.svg">
</picture>

## The reconciler, every 15 seconds

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/flow-diagrams--the-reconciler-every-15-seconds.dark.svg">
  <img alt="The reconciler, every 15 seconds diagram" src="diagrams/flow-diagrams--the-reconciler-every-15-seconds.light.svg">
</picture>
