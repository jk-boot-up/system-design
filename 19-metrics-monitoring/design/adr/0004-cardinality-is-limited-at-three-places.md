# 0004 Limits on the number of series, at three places

## Context

The cost of this system is the number of series, not the number of samples. Each active series holds labels, an open chunk and places in the index: about 2 600 bytes of heap with three hours of samples. One label with a customer number turns 6 series into 200 000. This is the usual way in which a metrics system dies.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| No limit | nothing is ever refused | one deployment can stop the monitoring of everybody, at the moment when it is needed |
| Limit per target | the guilty team is hit, and nobody else | 2 000 targets just below the limit are still too many |
| Limit for the whole store | memory is bounded | new and innocent series are refused too |
| Drop the worst label automatically | nothing to repair | sums silently change their meaning |

## Decision

All three limits that refuse openly, none that changes data silently:

1. `sampleLimit` per target. The **whole** scrape is refused and `up` becomes 0. Half a scrape would make every sum wrong without a sign.
2. `maxSeries` for the store. Known series go on, new ones are refused and counted in `store_samples_refused_total{reason="series_limit"}`. The graphs that are needed to find the explosion stay alive.
3. A query may load at most 20 million samples, or a quarter of the heap if that is less, and at most four queries run at a time.

`/api/v1/status/cardinality` names the metrics with the most series. The alert `SeriesNearLimit` fires before the limit does.

## Consequences

- A target over its limit looks "down", though it serves customers. The reason is written beside it on the page and in `/api/v1/targets`.
- A series lives in memory until its last sample moves into a block, up to three hours. A bad label that is repaired is felt that long.
- Numbers of customers, orders or sessions do not belong into labels. They belong into logs and traces.

## When to choose differently

A company-wide service with many teams needs limits per team, not per target. A store built for high cardinality (columnar, without an index entry per series) fits when every request really has to be looked at from any angle.
