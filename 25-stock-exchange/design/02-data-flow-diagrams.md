# Data flow

## Commands and events

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--commands-and-events.dark.svg">
  <img alt="Commands and events diagram" src="diagrams/data-flow-diagrams--commands-and-events.light.svg">
</picture>

Two things are worth noticing. Nothing flows from the event file back into matching, so the file can be deleted and made again. And the arrow from the member never touches a
database.

## Events to what people see

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--events-to-what-people-see.dark.svg">
  <img alt="Events to what people see diagram" src="diagrams/data-flow-diagrams--events-to-what-people-see.light.svg">
</picture>

The position in the feed and the rows change in the same transaction. That is the whole trick behind "each event counts once".

## What is private and what is public

| Data | Who may see it |
|---|---|
| Price, quantity and time of a trade; which side was the taker | everybody |
| Total quantity and number of orders at a price | everybody |
| Who stands behind an order or a trade | the exchange only; the other party does not learn it either |
| Own orders, balances, refusals | the member |
| The full feed with account numbers | gateways, with the secret for machines |

## Recovery

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--recovery.dark.svg">
  <img alt="Recovery diagram" src="diagrams/data-flow-diagrams--recovery.light.svg">
</picture>
