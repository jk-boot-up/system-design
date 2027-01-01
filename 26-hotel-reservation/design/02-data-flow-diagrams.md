# Data flow

## Context

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--context.dark.svg">
  <img alt="Context diagram" src="diagrams/data-flow-diagrams--context.light.svg">
</picture>

## Inside

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--inside.dark.svg">
  <img alt="Inside diagram" src="diagrams/data-flow-diagrams--inside.light.svg">
</picture>

## What is copied, and how old the copy can be

| Data | Truth | Copy | Age of the copy |
|---|---|---|---|
| Free rooms, price of a night | `room_nights` | Redis `av:{type}:{night}` | Usually milliseconds, at most 30 s |
| Hotel and room type | `hotels`, `room_types` | Memory of each node | At most 1 minute |
| Price and cancellation deadline of a booking | `reservations` | None; they were copied *from* the price list on purpose | Never changes |
| Did the money move? | The provider | `reservations.status`, `payment_ref` | Until the answer, or until the reconciler asks |
| Facts for other systems | `outbox` | Redis stream | About 1 s |

## Personal data

A reservation holds the guest's account name and dates. Card numbers never enter: the browser gives the card to the provider and receives a token. The search cache has no
personal data at all. Events carry the account name, because the mailer needs it; a reader outside the company would get an event without it.
