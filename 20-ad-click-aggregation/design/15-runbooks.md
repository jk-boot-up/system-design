# 15 Runbooks

`P='docker compose -f deploy/compose/compose.yaml exec -T postgres psql -U clicks -d clicks'` is used below.

## Numbers are not final any more

**Sign:** `watermark_age_seconds` over 120, `finalUpTo` in `/v1/freshness` stands still.

1. Which partition is behind? `$P -c "SELECT source_partition, owner, epoch, to_timestamp(watermark_ms/1000), updated_at FROM partition_progress ORDER BY watermark_ms NULLS FIRST LIMIT 5"`
2. `updated_at` is old and other partitions of the same owner move: look at the log of that worker.
3. `updated_at` is old for all partitions of a worker: the worker hangs or is gone. Restart it. No count can be lost or doubled by that.
4. `updated_at` is fresh, the watermark is old: the worker reads old records and is catching up. Compare `clicks_judged_total` with the rate of `clicks_written_total`. If it does not catch up, add workers (up to the number of partitions).
5. `watermark_ms` is empty: the partition was never read. Is `RAW_PARTITIONS` the same for all services?

One slow partition holds back all bills. That is intended: a bill without the clicks of one partition is wrong. Live numbers are not affected.

## "records were deleted before they were counted"

The aggregator was away for longer than the log is kept (7 days). It refuses to jump over the gap.

1. Give up the gap knowingly: `UPDATE partition_progress SET next_offset = <beginning of the log> WHERE source_partition = <n>`.
2. Write down the times of the gap. The bills for these minutes are too low and no replay can repair them.
3. Before it happens: alert when the oldest uncounted record is older than one day.

## The worker starts again and again with "no longer owns it"

Two workers write to the same partitions. This is safe, but one of them should not be there.

1. `SELECT owner, count(*), max(epoch) FROM partition_progress GROUP BY owner`. Epochs that grow by the second show the fight.
2. Usual cause: a second installation with the same database and another Kafka group, or a long pause of one worker (memory, processor). Look at the garbage collection metrics.
3. Stop the one that is too many.

## The database is away

**Sign:** `checkpoint_failures_total` grows, the log says "reading is paused".

Do nothing to the workers. They keep the counts of the last second, stop reading and try again each second. Repair the database. After that the lag goes down by itself. If the database came back from a backup, position and counts are
from the same moment, because they are in the same transaction: the workers read the missing part again. Restart all workers in that case, so that they take the position from the database.

## Kafka is away

**Sign:** `clicks_write_failed_total`, `clicks_spilled_total`, `clicks_waiting_on_disk` grow. Apps get `503`.

1. Repair Kafka. Do not delete collector pods and never their volumes.
2. When Kafka is back, `clicks_waiting_on_disk` must fall to zero within a minute.
3. The clicks of the outage have their real event times, so many are late. Replay the hours of the outage: `replay --from … --to … --reason "Kafka outage"`.
4. How long does the disk last? About 350 bytes for a click: 10 GB hold about 28 million clicks.

## A replay was held

1. `GET /v1/replays` shows before and after; `GET /v1/replays/{id}/differences` shows which ads changed.
2. One ad or one advertiser: probably fraud that the wider view of the replay found, or an app that was offline. Tell the advertiser, then run again with `--force`.
3. All ads: probably a changed rule or a wrong setting. Compare the rejections by reason before and after. Do not force it.
4. Clicks *before* were near zero: the stream was away. Force it.

## Taking a published replay back

`UPDATE published_minute SET run_id = <earlier run> WHERE window_start >= … AND window_start < …`, or `DELETE` the rows to return to the live counts. It is one transaction, and nothing is lost.

## One ad is very hot

It is split by itself within about 20 seconds: 10 to see it, 10 until the decision applies. `GET /hot` on the workers shows it, and the log says "ad … uses 8 partition(s)". If all partitions are already used and one worker is still at its limit, the
way out is more partitions, and that is a move to a new topic: hash and position both depend on the number.

## An unreadable record

`SELECT source_partition, log_offset, error, convert_from(payload, 'UTF8') FROM poison_record ORDER BY seen_at DESC LIMIT 5`. The partition went on. After the reader is repaired, a replay of that hour counts the record.
