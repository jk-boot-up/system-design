# Data flow

## Commands and events

```mermaid
flowchart LR
  C((member)) -->|JSON order| V[check form and token]
  V -->|64-byte command| S[number and time]
  S -->|command| J[(journal)]
  S -->|command| X[risk and matching]
  X <--> ST[(books, accounts, repeats in memory)]
  X -->|events, held back| R{committed?}
  J -->|forced here| R
  J -->|same bytes| J2[(journal of the standby)]
  J2 -->|forced there| R
  R -->|80-byte events| E[(event file)]
```

Two things are worth noticing. Nothing flows from the event file back into matching, so the file can be deleted and made again. And the arrow from the member never touches a
database.

## Events to what people see

```mermaid
flowchart LR
  E[(event file)] -->|LEVEL, TRADE| B[public book in memory]
  B -->|ten times a second at most| L((live stream))
  E -->|events of my command| A((answer to the member))
  E -->|batches up to 2,000| P[fold into few rows]
  P --> T[(orders, trades, candles, balances, book levels)]
  P --> N[(next event wanted)]
  T --> H((history))
```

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

```mermaid
flowchart LR
  S[(newest whole snapshot)] --> M[state at command n]
  J[(journal from n+1)] --> M2[state at the last command]
  M --> M2
  M2 -->|makes the events again| E[(event file, end replaced)]
```
