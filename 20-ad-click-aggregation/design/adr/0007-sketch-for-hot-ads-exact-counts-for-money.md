# ADR 0007: A count-min sketch finds hot ads; money is always counted exactly

## Context

A worker must notice within seconds that an ad has become hot. There can be a million different ads. It has to work with little memory for each partition, and it may be slightly wrong: the answer only decides about routing.

## Options

Measured with 1,000,000 clicks on 223,430 different ads, skewed as in real traffic:

| Option | Memory for each partition | Error |
|---|---|---|
| Exact map of all ads | about 100 bytes for each ad: 100 MB for a million | none |
| Sketch, epsilon 1 % | 5 KB | mean 1,126 clicks, worst 50,106 (the bound of 9,994 holds for 99 of 100 ads, not for all); the top 50 were wrong by at most 0.66 % |
| Sketch, epsilon 0.1 % | 53 KB | mean 80 clicks, worst 954; the top 50 were exact |
| Sketch, epsilon 0.01 % | 530 KB | mean 4 clicks, worst 28; the top 50 were exact |
| Count one of a hundred clicks | small | an ad with 1,000 clicks in ten seconds gives 10 ± 3 samples |

## Decision

A sketch with epsilon 0.1 % and 5 rows for each partition, cleared every 10 seconds, plus a list of 50 candidates, because a sketch can count names but cannot list them. It updates conservatively (only the smallest counters rise), which keeps the mean error far below the bound: 80 clicks where the theory allows 1,000.

A sketch never counts too low. So a hot ad is never missed; at worst a cool one is split without need, and that costs a few rows.

The top list of the report API does **not** use the sketch. It adds exact rows. An advertiser compares it with the bill.

## Consequences

- Memory for hot-ad detection does not grow with the number of ads.
- Conservative sketches cannot be added together. That does not matter, since each partition decides only for its own ads.
- The estimate can be seen at `/hot`.

## When to choose differently

If ads are few (under 100,000 for a worker), a plain map is simpler and exact. If one top list over all partitions is needed every second, use ordinary updates, so that sketches can be added, or the Space-Saving algorithm, which keeps names and counts together. Never use a sketch for something that appears on a bill.
