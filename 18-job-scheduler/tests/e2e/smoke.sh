#!/usr/bin/env bash
# A journey through the whole stack, with real containers that are killed and frozen on the way. Needs ./run.sh up. Takes about two minutes.
set -uo pipefail
. "$(dirname "$0")/../lib.sh"
RUN=smoke-$(date +%s); passed=0; failed=0
check() { # name, command...
  local n=$1; shift
  if "$@"; then passed=$((passed + 1)); echo "  ok    $n"; else failed=$((failed + 1)); echo "  FAIL  $n"; fi
}
trap '$COMPOSE unpause worker-1 worker-2 >/dev/null 2>&1; $COMPOSE up -d --no-build scheduler-1 scheduler-2 worker-1 worker-2 >/dev/null 2>&1' EXIT

echo "Two equal nodes"
check "each owns 32 of the 64 shards" until_true 40 owns scheduler-1 32
check "so does the other" until_true 5 owns scheduler-2 32
skew=$(curl -s $API2/v1/cluster -H "Authorization: Bearer $CLIENT" | json thisNode.clockSkewMs)
check "scheduler-2 has a clock that is ten minutes wrong ($skew ms)" [ "$skew" -gt 590000 ]

echo "A one-off job"
api PUT /v1/jobs/$RUN-once "{\"runAt\":\"$(in_seconds 2)\",\"tasks\":[{\"handler\":\"record\",\"payload\":{\"resource\":\"$RUN\",\"value\":\"hello\"}}]}" >/dev/null
done_once() { [ "$(api GET /v1/jobs/$RUN-once/runs | json 0.state)" = SUCCEEDED ]; }
check "runs and writes to the target" until_true 20 done_once
check "exactly once" [ "$(curl -s $TARGET/records/$RUN | json writes)" = 1 ]

echo "A cron job on every second"
api PUT /v1/jobs/$RUN-tick '{"cron":"* * * * * *","tasks":[{"handler":"noop"}]}' >/dev/null
sleep 8
api POST /v1/jobs/$RUN-tick/pause >/dev/null
late=$(sql "SELECT count(*), max(round(extract(epoch FROM r.created_at - r.scheduled_for) * 1000)) FROM job_run r JOIN job j ON j.id = r.job_id WHERE j.name = '$RUN-tick'")
echo "        runs | worst lag in ms: $late"
check "fires every second" [ "${late%% *}" -ge 6 ]

echo "A graph of tasks with a failure on the way"
api PUT /v1/jobs/$RUN-etl '{"tasks":[{"key":"extract","handler":"noop"},{"key":"clean","handler":"flaky","payload":{"failures":2},"dependsOn":["extract"],"backoffBaseMs":100},{"key":"count","handler":"noop","dependsOn":["extract"]},{"key":"report","handler":"noop","dependsOn":["clean","count"]}]}' >/dev/null
r=$(api POST /v1/jobs/$RUN-etl/runs "" k | json id)
check "two failures, then success, then the report" until_true 20 run_is "$r" SUCCEEDED
check "the same request key gives the same run" [ "$(api POST /v1/jobs/$RUN-etl/runs "" k | json id)" = "$r" ]
check "three attempts are on record for the flaky task" [ "$(sql "SELECT count(*) FROM task_attempt a JOIN task_run t ON t.id = a.task_run_id WHERE t.run_id = '$r' AND t.task_key = 'clean'")" = 3 ]

echo "A worker is killed in the middle of a task"
api PUT /v1/jobs/$RUN-kill "{\"tasks\":[{\"handler\":\"record\",\"payload\":{\"resource\":\"$RUN-kill\",\"value\":\"done\",\"workMs\":6000},\"backoffBaseMs\":100}]}" >/dev/null
r=$(api POST /v1/jobs/$RUN-kill/runs "" k | json id)
until_true 10 has_worker "$r"; w=$(owner_of_task "$r")
$COMPOSE kill -s KILL "$w" >/dev/null 2>&1; echo "        killed $w"
check "the other worker finishes it" until_true 50 run_is "$r" SUCCEEDED
check "the target has one write" [ "$(curl -s $TARGET/records/$RUN-kill | json writes)" = 1 ]
$COMPOSE up -d --no-build "$w" >/dev/null 2>&1

echo "A worker is frozen, loses its lease, and wakes up"
api PUT /v1/jobs/$RUN-freeze "{\"tasks\":[{\"handler\":\"record\",\"payload\":{\"resource\":\"$RUN-freeze\",\"value\":\"done\",\"workMs\":3000,\"ignoresInterrupts\":true},\"backoffBaseMs\":100}]}" >/dev/null
r=$(api POST /v1/jobs/$RUN-freeze/runs "" k | json id)
until_true 10 has_worker "$r"; w=$(owner_of_task "$r")
$COMPOSE pause "$w" >/dev/null 2>&1; echo "        froze $w"
check "the other worker does the task" until_true 50 run_is "$r" SUCCEEDED
$COMPOSE unpause "$w" >/dev/null 2>&1
stale() { [ "$(curl -s $TARGET/records/$RUN-freeze | json stale)" = 1 ]; }
check "the woken worker writes with its old token and is refused" until_true 20 stale
other=worker-1; [ "$w" = worker-1 ] && other=worker-2
check "the value of $other stands" [ "$(curl -s $TARGET/records/$RUN-freeze | json value)" = "done by $other" ]

echo "A scheduler node is killed"
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20; do echo "/v1/jobs/$RUN-gap-$i"; done > /tmp/$RUN.txt
at=$(in_seconds 9)
while read -r p; do api PUT "$p" "{\"runAt\":\"$at\",\"tasks\":[{\"handler\":\"noop\"}]}" >/dev/null; done < /tmp/$RUN.txt; rm -f /tmp/$RUN.txt
$COMPOSE kill -s KILL scheduler-1 >/dev/null 2>&1
all_fired() { [ "$(sql "SELECT count(*) FROM job_run r JOIN job j ON j.id = r.job_id WHERE j.name LIKE '$RUN-gap-%' AND r.state = 'SUCCEEDED'")" = 20 ]; }
check "all 20 jobs due after the kill still run" until_true 40 all_fired
check "scheduler-2 owns all 64 shards" until_true 20 owns scheduler-2 64
echo "        worst lag in ms: $(sql "SELECT max(round(extract(epoch FROM r.created_at - r.scheduled_for) * 1000)) FROM job_run r JOIN job j ON j.id = r.job_id WHERE j.name LIKE '$RUN-gap-%'")"
$COMPOSE up -d --no-build scheduler-1 >/dev/null 2>&1
check "after its return the shards are shared again" until_true 60 owns scheduler-1 32

echo "$passed passed, $failed failed"
[ "$failed" = 0 ]
