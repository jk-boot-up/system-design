# 0007 Keep traffic in memory and rebuild it from the log

## Context
The aggregator holds the last five minutes of observations. It will die at some point, and a dead aggregator must not look like an empty city.

## Options
| Option | Costs |
|---|---|
| Redis with counters per road and half minute | A network call per observation; an increment sent twice counts twice |
| Kafka Streams with a state store | Handles this well; brings its own repartition and changelog topics and a store on disk for a state that is five minutes old at most |
| Checkpoints in PostgreSQL | Heavy writing for data that is worthless after five minutes |
| **Memory, and reading five minutes of the log again** | A few seconds without new reports after a take-over |

## Decision
On taking over a partition the aggregator looks up the offset of "five minutes ago", reads from there, and publishes only after it has reached the end that it saw when it started. It never commits an
offset. The state depends only on the set of observations: buckets go by the time of the event, and each observation is recognised by vehicle, road and start time. Order and repetition do not matter.

The result goes to a compacted topic with one key per region. Each message is the whole state of its region, so the newest one is all a reader needs.

## Consequences
- Starting and recovering are the same code, which is therefore tested every day.
- A navigation node reads the compacted topic from the beginning and knows the traffic at once, also when no traffic node is alive.
- The matcher does commit offsets, after its output is stored. A crash in between repeats some positions; since its window then starts elsewhere, a few seconds of a few
  vehicles may be counted twice under different start times. A speed is metres over time, and double evidence leaves that ratio where it was.

## When to choose differently
When the window is a day instead of five minutes, reading it again takes too long; then a state store with checkpoints (Kafka Streams, Flink) is right.
