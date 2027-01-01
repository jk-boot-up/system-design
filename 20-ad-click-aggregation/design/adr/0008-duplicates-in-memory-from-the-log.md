# ADR 0008: Ids are remembered in memory and rebuilt from the log

## Context

To bill an impression once, a worker must know which ids it has seen. An impression can be billed for up to 11.5 minutes after it was shown, so ids of about 14 minutes are needed: at 10,000 clicks a second that are 8.4 million. The memory must survive a crash, or the first copy after a restart is billed.

## Options

| Option | For each click | After a crash |
|---|---|---|
| A table with a unique id | one insert and one index entry: 10,000 a second, all day | nothing to do |
| Redis with an expiry time | one network trip, about 100 bytes; and Redis and the counts can disagree after a crash | nothing, if Redis survived |
| A Bloom filter in memory | about 2 bytes for 0.1 % errors | must be saved or rebuilt; the errors are good clicks that nobody pays for |
| Saved state, as in Flink | a lookup in RocksDB, and a checkpoint of all ids | load the checkpoint |
| Fingerprints in memory, rebuilt from the log | 19.4 bytes, no network | read the last 16 minutes again |

## Decision

The last one. Each minute has its own set of 64-bit fingerprints in a flat array. A click is a copy if its fingerprint is in one of the sets that are at most 14 minutes away. Old sets are dropped as a whole.

It works only because the rule depends on nothing but the log. "Seen in the last 14 minutes" is defined by the times in the records, not by when memory was cleaned. A test rebuilds the memory in the middle of a random log and compares every later verdict with a run that never stopped.

A string in a `HashMap` needed 129 bytes for each id in the same measurement.

## Consequences

- No writes for ids at all, and no second store that could disagree with the counts.
- A partition that moves is not counted until its new owner has read 16 minutes again. One thread judges about 500,000 to 600,000 clicks a second in memory; with Kafka and JSON it is slower. At 10,000 clicks a second on 8 partitions, one partition has 1.2 million such records.
- Memory grows with traffic: 8.4 million ids are about 163 MB, spread over the workers.
- Two different ids with the same fingerprint would lose a click: about 4 in 10 trillion clicks.

## When to choose differently

If copies can come days later, memory is not enough: use a table with a unique key, partitioned by day, or a state store on disk. If restarts must take less than a few seconds, save the sets every minute to object storage and read only the last minute again.
