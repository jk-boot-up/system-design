# ADR 0003: Minutes close 30 seconds late, and late clicks are kept

## Context

A bill needs a moment after which a minute no longer changes. But clicks arrive in the wrong order: networks are slow, and apps send clicks that were made offline, hours later. No waiting time is long enough for all.

## Options

The share of late clicks was computed by `CoreBenchmark` for an assumed traffic: 97 % of the clicks arrive after 0.3 s on average, 2.5 % after 10 s, and 0.5 % after 4 minutes, each exponentially distributed. Real traffic has to be measured before the setting is trusted.

| Option | Late clicks | What it costs |
|---|---|---|
| Use the time of arrival | none, by definition | clicks land in the wrong minute, and after an outage thousands of them do. A recount gives other numbers |
| Delay of 5 s | 0.70 % | many corrections |
| Delay of 15 s | 0.51 % | |
| Delay of 30 s | 0.42 % | a minute is final half a minute after its end |
| Delay of 60 s | 0.35 % | |
| Delay of 120 s | 0.27 % | ids must be remembered for 14 minutes and not less |
| Keep every window open for a day | nearly none | no bill before tomorrow, and a day of windows in memory |

## Decision

30 seconds. The curve is flat after that: what is still missing then was mostly made offline, and one more minute does not bring it back. Late clicks are counted in their own column, never dropped silently, and the hourly replay adds them.

Two readers, two answers from the same rows: live numbers are shown from the first second, with `isFinal: false`; the bill waits.

Two rules protect the watermark. Event time is never later than the receipt, so a wrong clock cannot push it. And a partition without traffic follows the clock, but only after the broker has confirmed that there is nothing to read.

## Consequences

- The lowest watermark of all partitions counts, so one slow partition delays all bills.
- After an outage of Kafka many clicks are late. That is correct and needs a replay; the runbook says so.
- The delay is part of the calculation for how long ids are kept ([ADR 0008](0008-duplicates-in-memory-from-the-log.md)). A worker refuses to start with settings that do not fit together.

## When to choose differently

For budget control ("stop the ad at 100 dollars") use the live numbers and no watermark at all: a second of delay costs more than a late click. For daily bills only, the delay hardly matters; make it 5 minutes and replay less often. If most clicks come from apps, measure first: a delay that fits browsers may miss a tenth of them.
