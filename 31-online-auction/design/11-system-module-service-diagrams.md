# 11 System, module and service diagrams

## The system and its surroundings

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--the-system-and-its-surroundings.dark.svg">
  <img alt="The system and its surroundings diagram" src="diagrams/system-module-service-diagrams--the-system-and-its-surroundings.light.svg">
</picture>

## Services

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--services.dark.svg">
  <img alt="Services diagram" src="diagrams/system-module-service-diagrams--services.light.svg">
</picture>

## Why two services and not one or five

Bids must be fast and are many. Payments are slow, few, and talk to a company outside. They fail in different ways and need different rights: only the settlement service would hold the provider's password. That is a good border.

Bidding, endings and the live view stay together. Bids and endings use the same row and the same rules; a border between them would need a distributed agreement about the end. The live view would be the next part to become a service of its own, once
viewers need many more nodes than bids do.
