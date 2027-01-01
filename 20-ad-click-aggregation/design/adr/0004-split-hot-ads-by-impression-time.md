# ADR 0004: Partition by ad; split hot ads by device, from an impression time on

## Context

All clicks of an ad should reach one worker: then it can find copies and repeat clickers alone, and writes one row for each minute. But clicks are not spread evenly. In the load test 30 % of all clicks belong to one ad. One partition has one owner, so more workers do not help that ad.

## Options

| Option | Hot ad | Copies found in the stream | What it costs |
|---|---|---|---|
| By ad | one partition takes everything | yes | the busiest ad sets the limit of the system |
| By click id | spread evenly | yes | every partition sees every ad: up to 8 times more rows for each checkpoint with 8 partitions, 64 times with 64. The limit per device is gone |
| By ad and a random number, for all ads | spread | no: two copies go to two partitions | – |
| By ad; hot ads also by device, as soon as the decision arrives | spread | not around a change: a copy sent before and one sent after take different ways | a small error at every split |
| By ad; hot ads also by device, decided by the time of the impression | spread | yes, always | a table that all collectors must read; the split takes effect about 20 s after the ad becomes hot |

## Decision

The last one. The worker that owns the home partition of an ad measures its rate with a sketch. Above the limit it publishes `{ad, from, splits}`, with `from` 10 seconds in the future. A collector looks up the number of splits with the time in the token, not with its own clock. All copies of a click carry the same token, so they are routed alike
in whatever collector and at whatever moment.

Within a split ad the device picks the partition. So the clicks of a device stay together, and the limit of 3 a minute still works.

The number of splits is a power of two and grows at once, but shrinks only after a calm minute. Otherwise an ad near the limit would switch back and forth.

## Consequences

- There is no second stage of counting. The rows of a split ad differ in `source_partition`, and the reader adds them.
- The limit per network address counts for each partition alone and is too generous for a split ad. The replay corrects that.
- If a collector does not get the decision within 10 seconds, copies can go to two partitions, and one of them may be billed. A replay finds it. No click is lost.
- The number of partitions can never be changed in place.

## When to choose differently

If there are no limits per device and few different ads, partition by click id and be done: the load is always even. If the hot keys are known before (a big launch), write the split by hand ahead of time; the topic `ad-splits` accepts that. If the framework is Flink, use its two stages: count per ad and random part, then add up per ad, with the copies removed before.
