# 02 Data flow diagrams

## From a click to a number on a bill

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/data-flow-diagrams--from-a-click-to-a-number-on-a-bill.dark.svg">
  <img alt="From a click to a number on a bill diagram" src="diagrams/data-flow-diagrams--from-a-click-to-a-number-on-a-bill.light.svg">
</picture>

Two things flow in opposite directions. Clicks go from left to right. Split decisions go back from the aggregator to the collectors, because only the
aggregator sees how fast an ad is growing, and only the collectors can send its clicks somewhere else.

## What each store is the truth for

| Store | Truth for | Can be rebuilt from |
|---|---|---|
| `clicks.raw` | what happened | nothing: this is the source |
| `click_minute`, `click_rejected_minute` | what the stream decided | `clicks.raw`, while it is kept |
| `partition_progress` | which records are in those counts | nothing alone; it is only true together with the counts |
| `replay_minute` | what a recount decided | `clicks.raw` |
| `published_minute` | which of the two is in force | the list of runs in `replay_run` |
| `ad-splits` | how hot ads are routed | the traffic: a lost decision is made again within ten seconds |
| memory of a worker (ids seen, counts per device) | nothing | the last 16 minutes of `clicks.raw` |

## Personal data on the way

Device ids and network addresses arrive in the clear and end at the collector. From there on only a keyed hash of 16 hex digits is stored. The aggregator
needs to know that two clicks came from the *same* device, never from *which*.
