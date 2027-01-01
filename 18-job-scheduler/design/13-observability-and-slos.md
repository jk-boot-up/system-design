# 13 Observability and service level objectives

A scheduler that has stopped looks peaceful. There are no errors, because nothing happens. So the most important measurement is not an error rate but **lateness**, and the most important alert fires on silence.

## Objectives

| Objective | Target per 30 days | Measured by |
|---|---|---|
| Fire on time: planned time to firing transaction under 1 s | 99.9 % of runs | `scheduler_fire_lag_seconds_bucket` |
| Every shard has an owner | 99.95 % of minutes | sum of `scheduler_shards_owned` is 64 |
| The API answers without a 5xx | 99.95 % | `http_server_requests_seconds_count` |

The third number of the first line in words: of a million runs, 1000 may be later than a second. One crash of one of three nodes delays about a third of the jobs of ten seconds, which at 1200 runs per second is some 4000 runs. The objective for a month of 3 billion runs allows 3 million. Crashes are cheap; a database outage of an hour is not.

How long a task waits for a worker is **not** an objective of the scheduler. It depends on how many workers the owners run. It is measured and shown (`scheduler_start_lag`), so that both sides see where the time goes.

## Metrics

| Metric | Says |
|---|---|
| `scheduler_fire_lag_seconds` | histogram of lateness |
| `scheduler_fired_total`, `scheduler_skipped_total` | runs, and fire times that got none |
| `scheduler_start_lag_seconds` | planned time to claim |
| `scheduler_attempts_total{outcome}` | ends reported by workers |
| `scheduler_lease_expired_total` | workers that fell silent |
| `scheduler_end_fenced_total` | ends that came too late: the fencing token at work |
| `scheduler_shard_fenced_total` | firings refused because the shard had moved |
| `scheduler_shards_owned`, `scheduler_wheel_timers` | share and load of this node |
| `scheduler_clock_skew_ms`, `scheduler_clock_error_ms` | this computer's clock against the database; precision of the estimate |
| `scheduler_claims_waiting` | idle workers |
| `worker_attempts_total{end}`, `worker_running` | the worker's own view |

## Alerts

| Alert | Condition | Why | Runbook |
|---|---|---|---|
| Shards without an owner | sum of owned shards under 64 for 1 minute | jobs do not fire | [Shards without an owner](15-runbooks.md#shards-without-an-owner) |
| Firing late | 99th percentile over 1 s for 5 minutes | | [Firing is late](15-runbooks.md#firing-is-late) |
| The canary is silent | a job that runs every minute has not succeeded for 3 minutes | tests the whole path, workers included | |
| Leases run out | more than 1 % of attempts for 10 minutes | workers crash or freeze | [Workers fall silent](15-runbooks.md#workers-fall-silent) |
| Clock wrong | skew over 1 s for 10 minutes | the scheduler does not mind; others on that machine will | |

The **canary** is an ordinary job with the handler `noop`. It finds what the other four cannot: a queue that nobody reads.

## Logs

Text on this computer, JSON in the Elastic Common Schema in the cluster (`LOG_FORMAT=ecs`). A node logs changes of ownership, expired leases and failures. It does not log each run: at 1200 per second that would be the largest data stream of the system, and the database has it already. Payloads are never logged.

## Traces

A trace that begins with a fire time and ends hours later is of little use. Put the run identifier into the worker's traces as an attribute instead. It is in every claim.
