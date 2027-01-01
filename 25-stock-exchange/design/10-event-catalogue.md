# Events

One file, one order, no gaps. An event has 80 bytes; event *n* begins at byte 80 × (*n* − 1). Every command causes at least one event, and its last event carries the flag `LAST`, so a
reader knows when it has heard everything.

## Fields

| Byte | Field | Meaning |
|---|---|---|
| 0 | event number | 1, 2, 3, … |
| 8 | command number | which command caused it |
| 16 | time | the time of the command, in nanoseconds since 1970 |
| 24 | order | the incoming order in a trade |
| 32 | other order | the resting order in a trade; the amount of a deposit |
| 40, 44 | account, other account | 0 in public events |
| 48 | price | cents |
| 52 | quantity | see below |
| 56 | remaining | open after this event; number of orders for `LEVEL` |
| 60 | client order id | of the incoming order |
| 64 | other remaining | open quantity of the resting order after the trade |
| 68 | symbol | 2 bytes |
| 70, 71 | type, side | side of the incoming order |
| 72 | reason | for refusals and cancels |
| 73 | flags | 1 `LAST`, 2 `REPEATED`, 4 `KEPT_PRIORITY` |
| 76 | checksum | CRC-32C of bytes 0 to 75 |

## Types

| Number | Type | Meaning | Who uses it |
|---|---|---|---|
| 1 | `ACCEPTED` | The order has an id. Quantity as asked | answer, `orders` |
| 2 | `REJECTED` | A rule said no; with `REPEATED`, the earlier outcome | answer |
| 3 | `TRADE` | Two orders met. Price of the resting order | both members, `trades`, `candles`, `balances` |
| 4 | `CANCELED` | What was open is gone: `BY_OWNER`, `NOT_FILLED`, `SELF_TRADE`, `VOLATILITY` | answer, `orders` |
| 5 | `REPLACED` | New price and open quantity; same id | answer, `orders` |
| 6 | `LEVEL` | The **new total** at a price, not the change. 0 means the level is gone | public book |
| 7 | `DEPOSITED` | Money or shares arrived | `balances` |
| 8 | `HALTED` | Trading stopped, by `VOLATILITY` or an operator | public book |
| 9 | `RESUMED` | Trading goes on | public book |

## An example

Two sell orders wait: 10 at 100.01 (order 38) and 10 at 100.02 (order 37). Order 41 buys 15 at up to 100.02.

| Event | Type | Price | Quantity | Remaining | Flags |
|---|---|---|---|---|---|
| 118 | `ACCEPTED` #41 | 100.02 | 15 | 15 | |
| 119 | `TRADE` #41 with #38 | 100.01 | 10 | 5 | |
| 120 | `LEVEL` sell | 100.01 | 0 | 0 orders | |
| 121 | `TRADE` #41 with #37 | 100.02 | 5 | 0 | |
| 122 | `LEVEL` sell | 100.02 | 5 | 1 order | `LAST` |

## Rules for readers

1. Keep the next wanted number together with the result of the work, in one transaction.
2. After any break, log in with that number. Do not ask "what did I miss?".
3. An event number that is lower than the wanted one was already counted: skip it.
4. Unknown types are to be skipped, so that new ones can be added.

`LEVEL` carries totals on purpose. A reader that applies it twice still has the right book; with changes instead of totals it would be wrong for ever.
