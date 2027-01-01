# 0007 — Overbooking is a limit on the night, not an exception in the code

## Context

Some guests cancel late or never come. With 40 rooms and 7 % of guests missing, a hotel that sells 40 rooms has about three empty beds every night. Selling a few more
earns money, and now and then somebody has to be "walked" to another hotel, at the hotel's cost.

## Options

| Option | What it costs |
|---|---|
| Never overbook | About 2.8 empty rooms of 40 each night |
| Let staff ignore the limit by hand | Nobody knows afterwards whether a double booking was meant |
| A `sell_limit` per night next to `total` | One more column; every check uses it |

## Decision

`sell_limit = rooms + floor(rooms × percent / 100)`, stored per night, so a trade fair can have another value than a quiet Sunday. The conditional update and
the `CHECK` use `sell_limit`; the desk uses the real rooms. A guest without a room becomes `WALKED`, with a full refund, and that is an ordinary status, not a failure.

The percentage is advised, not decided, by arithmetic. If each guest arrives with probability *p*, arrivals are binomial, and `Overbooking.advise` finds the limit
with the lowest expected cost of empty rooms and walked guests. For 40 rooms, 93 % arrivals, 110 for an empty room and 300 for a walk, `GET /api/v1/staff/overbooking-advice` says 42: on average 1.2 rooms stay empty instead of 2.8, 0.25 guests a night are walked, and the expected cost falls from 308 to 204. With 43 it rises again to 265.

## Consequences

- Double booking by accident and overbooking on purpose can be told apart: the first is `held + sold > sell_limit` and is impossible; the second is `sold > total` and is planned.
- The model treats guests as independent. A group of 20 that cancels together, or a closed airport, breaks it. So the percentage is capped at 30.
- A small room type should not overbook: with 3 suites, 5 % is rounded down to none.

## When to choose differently

- Prepaid stays that cannot be cancelled have fewer missing guests: use a lower percentage.
- In some countries a refused guest has rights by law. Then the cost of a walk is higher, and the arithmetic says "none" by itself.
