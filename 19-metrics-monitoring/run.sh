#!/usr/bin/env bash
# The one command of this system.   ./run.sh up | demo | test | load | bench | down
set -euo pipefail
cd "$(dirname "$0")"
dc() { docker compose -f deploy/compose/compose.yaml "$@"; }
A=http://127.0.0.1:20900 B=http://127.0.0.1:20901 R=http://127.0.0.1:20902 S=http://127.0.0.1:20903
say() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }
q() { curl -s -G "$1/api/v1/query" --data-urlencode "query=$2"; }
# the value of a query with one result, or "nothing"
val() { q "$1" "$2" | python3 -c 'import json,sys; r=json.load(sys.stdin)["data"]["result"]; print("%.6g" % float(r[0]["value"][1]) if r else "nothing")'; }
inbox() { curl -s $S/inbox | python3 -c '
import json,sys
d=json.load(sys.stdin)
for m in d["messages"]:
    if m["receiver"] == "deadman": continue
    lines = m["firing"] or m["resolved"]
    print("   [%s] %s: %d alert(s): %s" % (m["receiver"], m["status"], len(lines), lines[0]["annotations"].get("summary", "")))'; }
wait_ready() { for u in $A/health/ready $B/health/ready $R/health/ready $S/health/ready; do
  for _ in $(seq 1 60); do curl -sf "$u" >/dev/null && continue 2; sleep 1; done; echo "$u does not answer" >&2; exit 1; done; }
wait_for() { # seconds, description, command...
  local n=$1 what=$2; shift 2
  for _ in $(seq 1 "$n"); do if "$@" >/dev/null 2>&1; then return 0; fi; sleep 1; done; echo "waited $n s in vain for: $what" >&2; exit 1; }
has() { curl -s "$1" | grep -q "$2"; }

# settled <server> <query> <least value>: after a disturbance (a smoke test, a fault) the windows need a moment to fill again
settled() {
  for _ in $(seq 60); do [ "$(val "$1" "($2) >= $3")" != nothing ] && return; sleep 1; done
  note "still not at $3 after a minute: $2"
}

demo() {
  wait_ready; curl -s -X DELETE $S/inbox >/dev/null; curl -s -X POST "$S/faults?clear" >/dev/null
  say "Scraping: who is watched, and what comes in"
  curl -s $A/api/v1/targets | python3 -c 'import json,sys; t=json.load(sys.stdin)["data"]; print("   %d targets, %d answer, %d samples in one round" % (len(t), sum(x["health"]=="up" for x in t), sum(x["samples"] for x in t)))'
  settled $A 'sum(rate(http_requests_total[30s]))' 45; note "requests a second in the shop: $(val $A 'sum(rate(http_requests_total[30s]))')"
  note "95% of checkouts are faster than $(val $A 'histogram_quantile(0.95, sum by (le) (rate(http_request_duration_seconds_bucket{route="/checkout"}[30s])))') s"

  say "An alert waits, fires, and is told once although two servers saw it"
  curl -s -X POST "$S/faults?errorRate=0.3" >/dev/null; note "30% of all requests now fail; the rule wants 10 s of that before it fires"
  wait_for 60 "a pending alert" has $A/api/v1/alerts '"alertname":"HighErrorRate"'; note "pending: $(date +%T)"
  wait_for 90 "a message" has $S/inbox 'of all requests to'; note "message: $(date +%T)"; inbox
  note "alerts that the router received twice and merged: $(curl -s $R/metrics | grep merged | cut -d' ' -f2)"
  curl -s -X POST "$S/faults?clear" >/dev/null; note "repaired; the rule needs the 30 s window to clear and 10 s of quiet"
  wait_for 120 "the end of the alert" has $S/inbox '"status":"resolved"'; inbox

  say "One label with a customer number in it"
  before=$(val $A store_head_series); note "series in memory before: $before"
  curl -s -X POST "$S/faults?users=2000" >/dev/null; sleep 6; note "2000 customers: $(val $A 'store_head_series{instance="metrics-a:8080"}') series; the culprit is on top of the list:"
  curl -s $A/api/v1/status/cardinality | python3 -c 'import json,sys; [print("   %6d %s" % (m["count"], m["name"])) for m in json.load(sys.stdin)["data"]["seriesByMetric"][:3]]'
  curl -s -X POST "$S/faults?users=50000" >/dev/null; sleep 5; note "50 000 customers: over the sample limit of the target, so the whole scrape is refused:"
  curl -s $A/api/v1/targets | python3 -c 'import json,sys; print("   " + next(x["error"] for x in json.load(sys.stdin)["data"] if x["job"]=="shop"))'
  curl -s -X POST "$S/faults?clear" >/dev/null; settled $A 'up{job="shop"}' 1; settled $B 'up{job="shop"}' 1

  say "A server is killed without warning"
  note "samples of the last minute before: $(val $A 'count_over_time(up{job="shop"}[1m])')"
  dc kill metrics-a >/dev/null 2>&1; note "metrics-a is gone; metrics-b still answers: up = $(val $B 'up{job="shop"}'), and it sees its twin missing"
  dc start metrics-a >/dev/null 2>&1; wait_ready
  dc logs --no-log-prefix metrics-a | grep store_open | tail -1 | sed 's/^/   /'
  note "samples of the last minute after: $(val $A 'count_over_time(up{job="shop"}[1m])') (the log was replayed; only the seconds of the outage are missing)"

  say "Blocks: what a sample costs on disk"
  curl -s $A/api/v1/status/store | python3 -c '
import json,sys
d=json.load(sys.stdin)["data"]
if not d["blocks"]: print("   no block yet: the first one is cut after three minutes")
for b in d["blocks"][-8:]: print("   %-34s %9d samples %6.2f bytes a sample" % (b["name"], b["samples"], b["bytes"]/b["samples"]))'
  note "The page with graphs, alerts and targets: $A"
}

case ${1:-} in
  up) dc up -d --build; wait_ready; echo "ready: $A (and $B); try ./run.sh demo" ;;
  demo) demo ;;
  test) for s in metrics-server alert-router demo-shop; do (cd services/$s && ./gradlew test -PwithContainers); done
        dc up -d --build; bash tests/e2e/smoke.sh ;;
  load) bash tests/performance/load.sh ;;
  bench) (cd services/metrics-server && ./gradlew test -PwithBench --tests '*StoreBench' --rerun | grep BENCH) ;;
  down) dc down -v ;;
  *) grep '^#   *\|^# The' "$0" | head -2; echo "usage: ./run.sh up | demo | test | load | bench | down"; exit 64 ;;
esac
