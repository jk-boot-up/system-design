# States

## Reservation, with the counter it stands in

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--reservation-with-the-counter-it-stands-in.dark.svg">
  <img alt="Reservation, with the counter it stands in diagram" src="diagrams/state-diagrams--reservation-with-the-counter-it-stands-in.light.svg">
</picture>

Each arrow that crosses a border changes the counters in the same transaction. There is no arrow from `PAYING` to `EXPIRED`: that is the most important missing line of this
picture. The enum `Status` holds the arrows, and any other change throws.

| Change | held | sold |
|---|---|---|
| to HELD (new) | + rooms | |
| PAYING → CONFIRMED | − rooms | + rooms |
| HELD → EXPIRED or RELEASED | − rooms | |
| CONFIRMED → CANCELLED | | − rooms, all nights |
| CONFIRMED → NO_SHOW or WALKED, CHECKED_IN → CHECKED_OUT | | − rooms, only nights from today on |

## Refund

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--refund.dark.svg">
  <img alt="Refund diagram" src="diagrams/state-diagrams--refund.light.svg">
</picture>

## A night in the cache

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/state-diagrams--a-night-in-the-cache.dark.svg">
  <img alt="A night in the cache diagram" src="diagrams/state-diagrams--a-night-in-the-cache.light.svg">
</picture>
