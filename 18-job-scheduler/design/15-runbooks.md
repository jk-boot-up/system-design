# 15 Runbooks

Start with `GET /v1/cluster` or the dashboard. It answers in one look: how many nodes live, who owns the shards, how much waits.

## Shards without an owner

**Seen as:** the sum of `scheduler_shards_owned` is under 64.

1. For up to 13 seconds after a crash this is normal. Wait.
2. `SELECT owner, count(*), max(lease_until) FROM shard_lease GROUP BY owner`. Leases that ran out and that nobody takes mean that the living nodes cannot write.
3. Look in the logs for `shards failed`. Usual reasons: no connection to the database, a full pool, a database that is read-only after a failover.
4. If nothing helps, restart the scheduler nodes one after the other. They hold no state. The misfire policies take care of the gap.

Never write to `shard_lease` by hand while nodes run. If you must, raise the epoch.

## Firing is late

**Seen as:** `scheduler_fire_lag_seconds` rises.

1. All jobs, or some? One node only means that its processor or its connection is slow. Stop it; the others take over at once.
2. All nodes: look at commit times in the database. A firing batch is one transaction, and slow disks slow it down directly.
3. Is it always at full minutes, and above all at midnight? Then too many jobs share one moment. Find them: `SELECT next_fire_at, count(*) FROM job WHERE state = 'ACTIVE' GROUP BY 1 ORDER BY 2 DESC LIMIT 5`. Ask the owners to set `spreadMs`.

## Tasks wait and nobody takes them

**Seen as:** the number of ready tasks grows, firing is on time.

1. `SELECT handler, count(*), min(available_at) FROM task_run WHERE state = 'READY' AND available_at <= now() GROUP BY 1`. One handler only: do its workers run? Was the handler renamed?
2. All handlers: add workers.
3. Is one job flooding the queue? Pause it, then cancel its runs.
4. Claims have become slow although little waits: `SELECT n_dead_tup, last_autovacuum FROM pg_stat_user_tables WHERE relname = 'task_run'`. Many dead rows and no vacuum point to a long open transaction. Find it in `pg_stat_activity` by `xact_start` and end it.

## Workers fall silent

**Seen as:** `scheduler_lease_expired_total` rises.

1. `SELECT job_name, worker_id, count(*) FROM task_attempt a JOIN task_run t ON t.id = a.task_run_id WHERE outcome = 'LEASE_EXPIRED' AND ended_at > now() - interval '1 hour' GROUP BY 1, 2 ORDER BY 3 DESC`.
2. Many workers, one job: that job kills its worker, most likely through memory. Pause it.
3. One worker, many jobs: that machine is ill. Remove it.
4. Everything at once: the workers could not reach the schedulers. Their logs say `heartbeat failed`.

## A run has failed

1. `GET /v1/runs/{id}` shows every attempt with its error.
2. Repair the cause.
3. `POST /v1/runs/{id}/retry` continues it. Tasks that succeeded are not repeated.

## The database was away for an hour

Do nothing at first. When it is back, the nodes find their shards within seconds and each job follows its policy. Expect a wave: every job with `FIRE_ALL` catches up. If the targets cannot take that, pause the largest jobs **before** the database returns to service, and resume them one after the other. A pause drops the missed times, so write down which jobs need them and run those by hand.

## A restore from a backup

The database is then in the past. Jobs that fired after the backup will fire again, with the same planned time. That is right for most and wrong for some. Before starting the nodes: `UPDATE job SET next_fire_at = now() WHERE state = 'ACTIVE' AND cron IS NOT NULL AND next_fire_at < now()` skips the missed times. Each of these jobs then fires once, now, instead of once per missed time. Then move the token sequence forward, because targets remember larger numbers than the
restored sequence knows: `SELECT setval('fencing_token', nextval('fencing_token') + 1000000000)`. Without this step every target refuses every write.
