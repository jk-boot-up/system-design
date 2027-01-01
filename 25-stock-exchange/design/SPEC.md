# Specification

What the exchange promises, in which words, and with which limits. Numbers marked "measured" are in
[results.md](../tests/performance/results.md); the others are goals or arithmetic.

## 1. Purpose

Members send orders to buy or sell shares of an invented company. The exchange keeps the open orders of each instrument in an **order book**, brings matching orders together,
tells both sides, and shows everybody the prices. It must be fair, it must never lose a confirmed order, and its answer must come quickly, above all for the slowest of a
hundred orders and not only for the average one.

### In scope

- Limit, market, immediate-or-cancel, fill-or-kill and post-only orders; cancel and replace.
- Price-time priority, trade at the price of the waiting order.
- A check of money and shares before each order.
- Protection against mistakes: price band, size limits, a halt after a fast move, no trade with oneself.
- A journal, recovery by replay, snapshots, a hot standby with automatic takeover.
- Market data: public book, trades, one-minute candles, a live stream.
- A history of orders and holdings for each member.

### Out of scope

- Clearing and settlement with other companies. Money and shares move at the moment of the trade, inside the exchange.
- Selling what one does not own, and credit.
- Opening and closing auctions, hidden and stop orders. The interview guide says how they would fit.
- Real members, real companies, rules of any real market.

## 2. Words

| Word | Meaning |
|---|---|
| Instrument | What is traded. Four are built in: `QFTHR` Quillfeather Paper, `MSGTE` Mossgate Power, `KTHBR` Kiteharbour Foods, `ZNTHL` Zanthel Robotics |
| Bid, ask | The best buy price and the best sell price |
| Resting order, maker | An order that waits in the book |
| Incoming order, taker | An order that trades at once with a resting one |
| Level | All orders of one side at one price |
| Command | An instruction: new, cancel, replace, deposit, halt, resume |
| Event | What happened because of a command |
| Sequencer | The place where commands get their number, and with it their order |
| Epoch | The number of a leadership; it grows with each change of the leading node |
| Commit number | The last command whose outcome may be told to anybody |
| Witness | One database row that decides which of two nodes may lead |

## 3. Instruments

Prices are whole cents from 1 to 65,535 (0.01 to 655.35). Quantities are whole shares from 1 to 1,000,000. Price times quantity is at most 100 million (10,000,000,000 cents).

## 4. Order types

| Type | Takes from the book | Rests in the book | If it cannot |
|---|---|---|---|
| `LIMIT` | up to its price | the remainder | – |
| `POST_ONLY` | never | all | refused with `WOULD_CROSS` if it would trade |
| `IOC` immediate or cancel | up to its price | never | the remainder is cancelled |
| `FOK` fill or kill | all of it, up to its price | never | refused with `CANNOT_FILL`, and nothing is traded |
| `MARKET` | up to the edge of the price band | never | the remainder is cancelled |

## 5. Rules of matching

1. A better price trades before a worse one. For a buy order, the lowest sell price is the best.
2. At the same price, the order that came first trades first.
3. A trade happens at the price of the resting order. A buyer who offered more gets the difference back at once.
4. An order that meets a resting order of the same account stops there; its remainder is cancelled with `SELF_TRADE`. The older order stays.
5. A replace at the same price with a smaller quantity keeps its place. Any other replace goes to the end of the queue at its price, and may trade at once.

## 6. Rules of risk

1. A buy order reserves price × quantity in cents. A sell order reserves the shares. What is reserved cannot back another order.
2. An order may not reach more than 10% through the last trade price (`PRICE_BAND`). A far-away order on the harmless side is allowed.
3. When a trade is more than 20% away from the price at the beginning of the current 60-second window, the instrument is halted. New orders are refused, cancels are allowed, and an operator resumes trading.

## 7. Repeats

`clientOrderId` is a positive number that a member uses once. The exchange remembers the last 262,144 of them, for all members together, with the outcome. The same number again changes nothing
and returns the earlier order, or the earlier refusal. A member whose order was refused therefore uses a new number to try again.

## 8. Guarantees

| Guarantee | How it is checked |
|---|---|
| A confirmed order survives the loss of either node | `FailoverTest`, `KilledProcessTest`, smoke test |
| Nothing is confirmed by two nodes | `anIsolatedPrimaryConfirmsNothing…`, `goingSoloAndTakingOverAtTheSameMomentHaveOneWinner` |
| Equal commands give equal states and events | `PropertiesTest`, digest at every 1,024th command |
| Money and shares are neither made nor lost by trading | `moneyAndSharesAreNeverMadeOrLost…` |
| A book is never crossed: the best bid is below the best ask | same test |
| Each event is counted once in the history | `ProjectionIT` |

## 9. Goals for speed and availability

| Goal | Value |
|---|---|
| Time from arrival until the outcome is published, 99 of 100 orders, at 2,000 commands a second on a local stack | below 50 ms |
| Commands a second through the whole path on a local stack | at least 20,000 |
| Takeover after the death of the primary | below 5 s |
| Memory of the default stack | 1,216 MB, limit of this repository 2,200 MB |

## 10. Architecture

```mermaid
flowchart LR
  M[Members] -->|HTTPS| G[exchange-gateway]
  G -->|commands, 64 bytes| A[engine-a primary]
  A -->|events, 80 bytes| G
  A -->|journal| B[engine-b standby]
  B -->|confirmations| A
  A -.->|only at a change| W[(witness row)]
  B -.->|only at a change| W
  G --> H[(history tables)]
  G -->|book and trades, live| P[Everybody]
```

The details are in the [high-level design](01-high-level-design.md).
