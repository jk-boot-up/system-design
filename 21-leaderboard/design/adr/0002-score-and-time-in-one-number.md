# 0002 Score and time in one number

## Context

Two players reach 840 points. The one who got there earlier should be ahead. A Redis sorted set orders by one number, and for equal numbers by the bytes of the member, so with the plain score the order of equals would follow the names.

Redis keeps that number as a double. A double counts whole numbers exactly up to 2^53. That is the budget: 53 bits.

## Options

| Option | Good | Costs |
|---|---|---|
| Plain score, ties by name | nothing to encode | unfair and visibly so: "why is zoe always ahead of me?" |
| Time in front of the member: `0004157393:mira` | no limit from the double | the member changes with every improvement, so a second structure must remember the old one to delete it; `ZSCORE mira` no longer works |
| Score plus a fraction, `840 + 1/t` | short | how many digits are left depends on the size of the score; with large scores the tie-break quietly disappears |
| **Whole number: 31 bits of score, 22 bits of time left** | exact, reversible, one comparison | limits: scores to 2,147,483,647, boards to 48.5 days, ties within one second fall back to the name |

## Decision

`key = score × 2^22 + (2^22 − 1 − seconds since the board opened)`, in `RankKey`. The time runs backwards, so earlier is larger.

Why 22 bits: a season has 28 days = 2,419,200 seconds. 21 bits hold 2,097,152, which is too few. 22 bits hold 4,194,304. The other 31 bits go to the score.

The time is the server's time of acceptance, stored in `submission`. A filling after a loss therefore gives the same number as the live path did.

## Consequences

- The best result is the **largest key**. `ZADD … GT` and `WHERE excluded.sort_key > …` need no further logic, and [0003](0003-ledger-and-outbox.md) builds on that.
- A later equal score has a smaller key, so it is ignored without a special case.
- Lua must never turn a key into a number and print it: that gives `4.5e+15`. The scripts pass keys on as text. A test uses the largest possible keys to hold this down.
- An all-time board does not fit: 48.5 days is the end.

## When to choose differently

- For an all-time board, use minutes instead of seconds: 22 bits then reach 7.9 years.
- If scores can exceed two thousand million, or ties in the same second matter (speed runs), 53 bits are not enough. Then use a structure of your own with a real comparator, such as the skip list here, or two sorted sets.
- If equal scores should share a place ("both are second"), leave the time out and count distinct scores ahead.
