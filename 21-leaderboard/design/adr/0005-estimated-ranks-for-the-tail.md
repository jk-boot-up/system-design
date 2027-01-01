# 0005 Estimated ranks for the long tail

## Context

A player at place 512,340 opens the game. The exact number costs a question to every shard. It is out of date before it is on the screen, and the player reads it as "about half a million". Yet there are far more such players than players near the top.

## Options

| Option | Error | Costs |
|---|---|---|
| Always exact | none | one call per shard for every look |
| Exact for the best 10,000, "10,000+" for the rest | none, but no answer | tells 99 % of the players nothing |
| Histogram with equal score ranges | unlimited: half the players may share one range | small, simple |
| Kept places at even distance, every 1,000th | at most 500 places: useless near the top, needlessly fine at the end | grows with the board |
| **Kept places that grow by a factor** | at most half the factor, relative to the rank | a few hundred numbers per shard |

## Decision

Each node takes a summary of each open board every five seconds: per shard the keys at places 0, 1, 2 … and then at places that grow by 1 + ε, with ε = 0.02.

**Why the error is bounded.** Say my key falls between two kept places p and q of a shard. Then at least p + 1 and at most q players are ahead of me there. The middle of that is wrong by at most half the distance, and the distance is at most ε × p. So the error in one shard is at most ε/2 of my position there. Added over the shards it is at most ε/2 of my rank. A test checks this for every one of 100,000 players.

Measured with a million players in 4 shards (`./gradlew bench`):

| ε | Keys kept | Memory | Mean error | Worst beyond rank 100 | Time per estimate |
|---|---|---|---|---|---|
| 0.10 | 492 | 7,872 bytes | 2.153 % | 4.927 % | 343 ns |
| 0.05 | 904 | 14,464 bytes | 1.042 % | 2.475 % | 375 ns |
| **0.02** | 2,040 | 32,640 bytes | 0.356 % | 0.986 % | 453 ns |
| 0.01 | 3,780 | 60,480 bytes | 0.139 % | 0.493 % | 502 ns |

With `rank=auto` the estimate comes first. If it says 10,000 or better, the rank is counted. Otherwise the estimate is the answer, marked `exact: false` with `marginPercent: 1.0`.

## Consequences

- A rank in the tail costs one lookup in the player's home shard (the key), whatever the number of shards.
- The summary is up to five seconds old. The bound holds for the board at that moment; movement since then comes on top.
- The summaries survive an outage of Redis in memory. Ranks in the tail stay cheap just when PostgreSQL is busy.
- A player who improves and moves from 10,100 to 9,900 sees the number change from rounded to exact. An interface should round what is estimated.

## When to choose differently

- With one to four shards and moderate traffic, exact ranks are cheap enough for everybody: ask with `rank=exact`.
- If the rank decides something (a prize for the best 50,000), it must be exact and come from the closed board.
- For percentiles only ("top 5 %"), a summary with ε = 0.10 is plenty.
