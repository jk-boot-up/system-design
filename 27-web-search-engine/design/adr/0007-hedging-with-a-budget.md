# 0007 A second call when the first is late, within a budget

## Context
Every machine stalls now and then. If one call in a hundred does, then with 500 shards 1 − 0.99⁵⁰⁰ = 99.3 % of searches meet a stall. Making single machines perfect is not possible; not waiting for them is.

## Options
| Option | Gives | Costs |
|---|---|---|
| Nothing | simple | the rare stall becomes the normal case |
| Two calls at once, always | the best times | twice the machines, and they are the main cost |
| Retry after an error | helps against dead machines | a stall is not an error; the deadline passes |
| A second call after the usual time | nearly the best times | a few more calls, and some care |

## Decision
The second call goes to another copy when the first has taken longer than 95 of 100 calls take **on the fastest copy of that shard**. Extra calls are limited to 10 % with up to ten saved up. Besides, each call goes to the copy with the smallest product of average time and open calls.

## Consequences
- Measured with a stall of 150 ms in 1 of 20 leaf calls: 95 of 100 searches were answered within 155 ms without a second call, and within 36 ms with one. It cost 7.9 % more calls. Without any stalls the second calls were 4.1 %.
- The slowest one percent improved less, from 178 to 128 ms. Some stalls hit both copies, and some come from the root itself, where a second call does not help.
- Measuring over both copies together would fail just when it is needed: a copy that is always slow delivers half of the answers, and the common 95th percentile is then its own slowness.
- A cancelled call still teaches something. It took *at least* this long; that is noted if it is more than usual, and ignored if it is less, or a copy would look quick because its calls were cancelled early.
- When everything is slow the budget is soon empty, and the extra calls stop. That is intended.
- Only calls that change nothing may be sent twice. All calls to leaves are of this kind.

## When to choose differently
With a single copy of each shard, or when the time is spent on the query itself: a query that is expensive is just as slow on the second machine, and the extra call is pure waste.
