# 0003 Partition vehicles by vehicle, roads by region

## Context
Two steps of the traffic pipeline need opposite groupings. Map matching needs all positions of one vehicle in order. The speed of a road needs the observations of all
vehicles on it. One partition key cannot give both.

## Options
| Option | Costs |
|---|---|
| One stage, keyed by vehicle | Every node sees a tenth of each road's vehicles; the partial sums must be merged somewhere anyway |
| One stage, keyed by map square | A vehicle that crosses a border loses its history, and matching near the border becomes guesswork |
| **Two stages with a second topic between them** | Every observation crosses the log twice; about one second more until a report is counted |
| All in one large node | Works for one city; no way to grow and no spare |

## Decision
`gps-positions` is keyed by the vehicle's pseudonym. The matcher writes to `road-observations`, whose partition is the region of the road. The regions are not squares: they are
the eight parts left by the first three cuts of nested dissection, the same cuts that build the routing order.

## Consequences
- The regions have similar numbers of junctions and short borders along rivers, so a trip changes its region rarely.
- An aggregator owns whole regions and can publish the complete state of each: the reader needs no merging, only "newest per region wins".
- The partition count (four) limits the aggregators to four. Eight regions on four partitions leave room for one doubling without cutting the map anew.
- For a country the same cuts give the pieces of the routing graph itself: each node holds some regions in full and the separators of all.

## When to choose differently
With fewer than some thousand positions a second one consumer does both steps in memory. Then the second topic is only cost.
