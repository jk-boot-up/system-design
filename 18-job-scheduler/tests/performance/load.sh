#!/usr/bin/env bash
# Three loads, about a minute and a half: creating jobs, thousands of jobs due at one instant, and a steady stream. Needs ./run.sh up.
# Lag is read from the database: planned time, time of the firing transaction, time of the claim, time of the end are all taken from one clock.
set -euo pipefail
. "$(dirname "$0")/../lib.sh"
cd "$(dirname "$0")"
L=load-$(date +%s)
percentiles() { # name pattern
  sql "WITH x AS (SELECT extract(epoch FROM r.created_at - r.scheduled_for) * 1000 AS fired, extract(epoch FROM t.started_at - r.scheduled_for) * 1000 AS started, extract(epoch FROM t.finished_at - r.scheduled_for) * 1000 AS ended
       FROM job_run r JOIN job j ON j.id = r.job_id JOIN task_run t ON t.run_id = r.id WHERE j.name LIKE '$1' AND t.state = 'SUCCEEDED')
       SELECT format('%-22s p50 %s ms, p95 %s ms, p99 %s ms, max %s ms', n, round(percentile_cont(0.5) WITHIN GROUP (ORDER BY v)), round(percentile_cont(0.95) WITHIN GROUP (ORDER BY v)), round(percentile_cont(0.99) WITHIN GROUP (ORDER BY v)), round(max(v)))
       FROM x, LATERAL (VALUES ('planned to fired', fired), ('planned to claimed', started), ('planned to finished', ended)) AS s(n, v) GROUP BY n ORDER BY min(v)"
}
finished() { sql "SELECT count(*) FROM job_run r JOIN job j ON j.id = r.job_id WHERE j.name LIKE '$1' AND r.state = 'SUCCEEDED'"; }
all_finished() { [ "$(finished "$1")" -ge "$2" ]; }

echo "Creating 5000 jobs, 32 requests in flight"
java CreateJobs.java $L-burst 5000 "$(in_seconds 45)" 32
echo; echo "All 5000 are due at the same instant"
until_true 120 all_finished "$L-burst-%" 5000 || { echo "not finished: $(finished "$L-burst-%")"; exit 1; }
percentiles "$L-burst-%"
sql "SELECT 'finished 5000 tasks within ' || round(extract(epoch FROM max(r.finished_at) - min(r.scheduled_for)), 1) || ' s: ' || round(5000 / extract(epoch FROM max(r.finished_at) - min(r.scheduled_for))) || ' per second' FROM job_run r JOIN job j ON j.id = r.job_id WHERE j.name LIKE '$L-burst-%'"

echo; echo "Steady: ${STEADY:-200} jobs that fire every second, for 30 seconds"
java CreateJobs.java $L-steady ${STEADY:-200} '* * * * * *' 16
sleep 30
sql "UPDATE job SET state = 'PAUSED' WHERE name LIKE '$L-steady-%'"
sleep 3
percentiles "$L-steady-%"
sql "SELECT count(*) || ' runs, ' || count(*) FILTER (WHERE r.state <> 'SUCCEEDED') || ' not finished, ' || round(count(*) / extract(epoch FROM max(r.scheduled_for) - min(r.scheduled_for))) || ' per second' FROM job_run r JOIN job j ON j.id = r.job_id WHERE j.name LIKE '$L-steady-%'"
echo; sql "SELECT 'one finished run takes ' || (pg_total_relation_size('job_run') + pg_total_relation_size('task_run') + pg_total_relation_size('task_attempt')) / (SELECT count(*) FROM job_run) || ' bytes with indexes and free space, one job ' || (pg_total_relation_size('job') + pg_total_relation_size('job_task')) / (SELECT count(*) FROM job)"
docker stats --no-stream --format '{{.Name}}  {{.MemUsage}}' | grep '^job-scheduler' || true
sql "DELETE FROM job WHERE name LIKE '$L-%'"
