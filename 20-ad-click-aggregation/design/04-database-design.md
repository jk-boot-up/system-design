# 04 Database design

PostgreSQL 18, one database, owned by the aggregator (`services/click-aggregator/src/main/resources/db/migration/V1__click_counts.sql`). The report API reads through a role that has only `SELECT`.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--database-design.dark.svg">
  <img alt="Database design diagram" src="diagrams/database-design--database-design.light.svg">
</picture>

## The three decisions in this schema

**The partition is part of the key.** A split ad is counted by several workers at the same time. If they all added to one row, each would wait for the row lock of the others, once a second, exactly for the
busiest ad. With the partition in the key every row has one writer. The price is that a reader adds up to 8 rows (up to 64 in a large setup) for a minute of a split ad; an ad that is not split still has one.

**The position is in the same database as the counts.** `partition_progress` is not bookkeeping on the side. The transaction that adds counts also moves `next_offset`, with the condition that it still has the expected value and
that the `epoch` is still ours:

```sql
UPDATE partition_progress SET next_offset = ?, watermark_ms = ?, max_received_ms = ?, updated_at = now()
 WHERE source_partition = ? AND epoch = ? AND next_offset = ?
```

If no row changes, the whole transaction is rolled back. That one condition covers three cases: a worker that lost its partition, a checkpoint that is sent twice, and two workers that both believe they are the owner.

**A replay never overwrites.** Its rows carry a run id. `published_minute` says which run is in force for a minute; if there is no row, the live counts are. Publishing an hour is 60 small rows in one transaction, whatever the number of ads.
The views `ad_minute` and `ad_rejected_minute` hide the choice from every reader. Going back to an earlier run is the same small change.

## Access paths

| Question | Path |
|---|---|
| Clicks of one ad over time | primary key `(ad_id, window_start, …)`: a day is one range of at most 1,440 rows for each partition of the ad |
| Checkpoint | the same key, for the conflict check |
| Top ads in a range | `click_minute_by_time (window_start)`, then a sum over all ads of the range: the expensive one |
| Is a minute final? | the lowest `watermark_ms` of a table with as many rows as partitions |

## Size and lifetime

A row of `click_minute` is about 100 bytes with its two index entries (24 bytes header, about 20 for the ad id, 8 + 2 + 8 + 8 for the rest, plus the key again in the index). 100,000 active ads in a minute make
100,000 × 1,440 × 100 bytes = 14.4 GB a day. So minutes are not kept for ever: a sensible plan is 90 days in minutes and then one row for each hour. Neither the clean-up nor the hourly table is built here; at this size the table should first be
partitioned by day, so that an old day is dropped and not deleted row by row.

`partition_progress` is written once a second for each partition and has a handful of rows. Its dead row versions are removed by the normal autovacuum; at 64 partitions that is 5.5 million updates a day, still small.

## Types

Money is a `bigint` in millionths of a dollar; sums of integers do not round. Windows are `timestamptz`, so a query in a local time zone cannot shift them. Watermarks are milliseconds as `bigint`, because they are compared with the
timestamps in Kafka and never shown as they are.
