# 13 Observability and service level objectives

## What is promised

A service level objective (SLO) is a promise about a number that a user can feel.

| Promise | Goal | Measured by |
|---|---|---|
| A person who clicks is sent on | 99.95 % of redirects answered, 99 % within 150 ms | `http_server_requests` of the collector, path `/c/{token}` |
| No accepted click is lost | 100 %; there is no budget for this one | records in the log = verdicts in the books, checked after every load and smoke test |
| Live numbers are fresh | 99 % of the minutes: a click is visible after 5 s | the probe of the load test; in production a synthetic click each minute |
| A minute becomes final | 99 % within 2 minutes after its end | `watermark_age_seconds` |
| Bills agree with the raw log | stream and replay differ by less than 1 %, late clicks included | `clicks_before` and `clicks_after` of the hourly run |

The second line has no percentage on purpose. A lost click is not bad luck, it is a bug, and the system is built so that it can be shown.

## Metrics

| Metric | From | Tells |
|---|---|---|
| `clicks_written_total`, `clicks_write_failed_total` | collector | the traffic, and whether Kafka takes it |
| `clicks_spilled_total`, `clicks_waiting_on_disk` | collector | clicks that exist only on one disk: the most urgent number of the system |
| `clicks_judged_total{verdict}` | aggregator | every record by its verdict; the share of each reason shows attacks and broken apps |
| `clicks_reread_total` | aggregator | how much was read again after a partition moved |
| `clicks_unreadable_total` | aggregator | records in `poison_record` |
| `watermark_age_seconds` | aggregator | how far the last final moment is behind the clock |
| `partitions_owned` | aggregator | the sum over all workers must be the number of partitions |
| `checkpoint_seconds`, `checkpoint_failures_total` | aggregator | the database |
| `http_server_requests_seconds` | collector, report API | latency and errors for each path |

The lag in records can also be read with the normal Kafka tools: the workers write their position to the group `click-aggregator` for that purpose only.

## Alerts

| Alert | Condition | Why this and not something else |
|---|---|---|
| Clicks only on a disk | `clicks_waiting_on_disk > 0` for 2 minutes | page someone: a lost disk now means lost money |
| Final time stands still | `watermark_age_seconds > 120` for 5 minutes | covers a dead worker, a hanging partition, an unreachable Kafka and a slow database with one number |
| Partition without an owner | `sum(partitions_owned)` is below the number of partitions for 2 minutes | – |
| A reason explodes | the share of one verdict is 3 times its value of the same hour a week ago | an attack, or a new version of an app with a wrong clock |
| Replay held or failed | the job did not end with 0 | bills for that hour are not corrected yet |
| Unreadable records | any | a new collector writes something the aggregator does not understand |

There is no alert on processor load or on the lag in records. Neither says whether anybody is affected; the age of the watermark does.

## Logs and traces

All services log one JSON object on each line. (The compose stack switches the two web services to plain text, for reading.) A single click is not logged: the raw log is the record of every click, and it can be searched by offset and time. What is logged are events that are
rare and change something: a partition is taken with an epoch and two offsets, an ad is split, a checkpoint fails, clicks wait on the disk.

Tracing of single clicks is not built. The path has one asynchronous step, and `receivedAt` in the record together with `updated_at` in the database answers where the time went.
