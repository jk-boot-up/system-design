# ADR 0007: Money is a whole number

## Context

Amounts are added, compared, multiplied by a fee, sent as JSON, stored, and summed over millions of rows. The result has to be equal to somebody else's, to the last unit.

## Options

| Option | Good | Bad |
|---|---|---|
| `double` | Fast, everywhere | 0.1 + 0.2 is 0.30000000000000004. Sums depend on their order. Never for money |
| `BigDecimal` and `numeric` | Exact, any number of decimals | 1.0 and 1.00 are not `equals`; rounding can happen, or be forgotten, at every step; JSON numbers become `double` in a browser |
| **`long` in the smallest unit, with the currency beside it** | Exact, small, fast, one meaning. Safe in a browser up to 2^53, which is 90 trillion euros | The reader must know the currency's decimals; fees still need a rounding rule |

## Decision

`Money(long minor, String currency)` in Java, `BIGINT` with `CHECK` in the database, `amount` in JSON. Additions use exact arithmetic and fail on overflow instead of turning negative. Two currencies cannot be added. The number of decimals comes from the currency: 1250 is 12.50 EUR, 1250 JPY and 1.250 KWD.

A fee is a share in basis points. It is computed with big integers and rounded **once**, half to even. Over 1,000 amounts whose fee is exactly a half, a test shows that rounding all halves up would give away 500 units, and half to even gives away none.

When an amount is split, one side is computed and the other is the rest: the merchant gets `amount − fee`, never a second rounded share. So the parts always add up.

## Consequences

- The largest amount in a `long` is 92 quadrillion euros. The sum of the whole ledger fits.
- The API has a `display` field for people, so nobody divides by 100 by habit and gets yen wrong.
- Reports from a provider in decimals have to be converted at the gateway, and only there.

## When to choose differently

Exchange rates, interest for a day, or prices for a thousandth of a cent (advertising, cloud usage) need more digits than the currency has. Compute there with `BigDecimal` or a finer unit, and round when it becomes a payment.
