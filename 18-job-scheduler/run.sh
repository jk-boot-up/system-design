#!/usr/bin/env bash
# ./run.sh up | demo | test | load | bench | down
set -euo pipefail
cd "$(dirname "$0")"
. tests/lib.sh
say() { printf '\n\033[1m%s\033[0m\n' "$1"; }
tell() { printf '  %s\n' "$1"; }

up() {
  $COMPOSE up -d --build --wait
  tell "Dashboard: http://127.0.0.1:20881/#$CLIENT (the part after # is the local access token)"
}

attempts() { api GET "/v1/runs/$1" | python3 -c 'import json,sys
d=json.load(sys.stdin); names={t["id"]:t["key"] for t in d["tasks"]}
for a in d["attempts"]: print("  %-9s attempt %d  token %-5d %-9s %-14s %s" % (names[a["taskId"]], a["attempt"], a["fencingToken"], a["workerId"], a["outcome"], a["error"] or ""))'; }

demo() {
  local n=demo-$(date +%s) r w
  say "Two nodes share 64 shards, and nobody is the leader"
  until_true 40 owns scheduler-1 32 || true
  sql "SELECT '  ' || owner || ' owns ' || count(*) || ' shards' FROM shard_lease WHERE lease_until > now() GROUP BY owner ORDER BY owner"
  tell "The clock of scheduler-2 is wrong by $(curl -s $API2/v1/cluster -H "Authorization: Bearer $CLIENT" | json thisNode.clockSkewMs) ms, on purpose. Watch whether its jobs are late."

  say "A job on every second, for six seconds"
  api PUT /v1/jobs/$n-tick '{"cron":"* * * * * *","tasks":[{"handler":"noop"}]}' >/dev/null
  sleep 6.5; api POST /v1/jobs/$n-tick/pause >/dev/null
  sql "SELECT '  planned ' || to_char(r.scheduled_for, 'HH24:MI:SS.MS') || '  fired ' || round(extract(epoch FROM r.created_at - r.scheduled_for) * 1000) || ' ms later' FROM job_run r JOIN job j ON j.id = r.job_id WHERE j.name = '$n-tick' ORDER BY r.scheduled_for"

  say "The night the clocks change"
  tell "'30 2 * * *' in Berlin, spring: 02:30 does not exist on 28 March 2027, so it fires when the clock jumps."
  api POST /v1/schedules/preview '{"cron":"30 2 * * *","zone":"Europe/Berlin","from":"2027-03-26T12:00:00Z","count":3}' | python3 -c 'import json,sys; [print("    "+t["local"]) for t in json.load(sys.stdin)]'
  tell "Autumn: 02:30 happens twice on 31 October 2027, and the job runs once."
  api POST /v1/schedules/preview '{"cron":"30 2 * * *","zone":"Europe/Berlin","from":"2027-10-29T12:00:00Z","count":3}' | python3 -c 'import json,sys; [print("    "+t["local"]) for t in json.load(sys.stdin)]'

  say "Four tasks that wait for each other, one of them unreliable"
  api PUT /v1/jobs/$n-etl '{"tasks":[{"key":"extract","handler":"noop"},{"key":"clean","handler":"flaky","payload":{"failures":2},"dependsOn":["extract"],"backoffBaseMs":300},{"key":"count","handler":"noop","dependsOn":["extract"]},{"key":"report","handler":"noop","dependsOn":["clean","count"]}]}' >/dev/null
  r=$(api POST /v1/jobs/$n-etl/runs "" go | json id); until_true 20 run_is "$r" SUCCEEDED; attempts "$r"

  say "A worker is killed in the middle of its task"
  api PUT /v1/jobs/$n-kill "{\"tasks\":[{\"handler\":\"record\",\"payload\":{\"resource\":\"$n-kill\",\"workMs\":5000},\"backoffBaseMs\":100}]}" >/dev/null
  r=$(api POST /v1/jobs/$n-kill/runs "" go | json id); until_true 10 has_worker "$r"; w=$(owner_of_task "$r")
  $COMPOSE kill -s KILL "$w" >/dev/null 2>&1
  tell "Killed $w. Its lease has to run out first: at most 15 seconds."
  until_true 50 run_is "$r" SUCCEEDED; attempts "$r"; $COMPOSE up -d --no-build "$w" >/dev/null 2>&1

  say "A worker freezes, is given up, and wakes up again"
  local kind
  for kind in true false; do
    api PUT /v1/jobs/$n-freeze-$kind "{\"tasks\":[{\"handler\":\"record\",\"payload\":{\"resource\":\"$n-$kind\",\"value\":\"result\",\"workMs\":3000,\"ignoresInterrupts\":true,\"fenced\":$kind},\"backoffBaseMs\":100}]}" >/dev/null
    r=$(api POST /v1/jobs/$n-freeze-$kind/runs "" go | json id); until_true 20 has_worker "$r"; w=$(owner_of_task "$r")
    $COMPOSE pause "$w" >/dev/null 2>&1
    until_true 50 run_is "$r" SUCCEEDED
    tell "Froze $w; the other worker has written: $(curl -s $TARGET/records/$n-$kind | json value)"
    $COMPOSE unpause "$w" >/dev/null 2>&1; sleep 4
    [ $kind = true ] && tell "With a fencing token, after $w woke up: '$(curl -s $TARGET/records/$n-$kind | json value)'. The late write was refused." \
                     || tell "Without one, after $w woke up: '$(curl -s $TARGET/records/$n-$kind | json value)'. The old result has replaced the new one."
  done
  say "Done"; tell "Dashboard: http://127.0.0.1:20881/#$CLIENT"
}

case "${1:-}" in
  up) up ;;
  demo) demo ;;
  test) (cd services/scheduler-service && ./gradlew test -PwithContainers); (cd services/worker-service && ./gradlew test); up; bash tests/e2e/smoke.sh ;;
  load) bash tests/performance/load.sh ;;
  bench) (cd services/scheduler-service && ./gradlew -q wheelBench) ;;
  down) $COMPOSE down -v ;;
  *) echo "usage: ./run.sh up | demo | test | load | bench | down"; exit 64 ;;
esac
