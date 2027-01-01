#!/usr/bin/env bash
# A journey on the compose stack: scraping, a query on both servers, an alert told once, a silence, a pager that is out of order, a push that is
# repeated, a target that dies, a server that is killed and comes back with its samples, and a block on disk.
set -euo pipefail
cd "$(dirname "$0")/../.."
A=http://127.0.0.1:20900 B=http://127.0.0.1:20901 R=http://127.0.0.1:20902 S=http://127.0.0.1:20903
dc() { docker compose -f deploy/compose/compose.yaml "$@"; }
fail() { echo "FAIL: $*" >&2; exit 1; }
ok() { echo "ok: $*"; }
q() { curl -s -G "$1/api/v1/query" --data-urlencode "query=$2" ${3:+--data-urlencode "time=$3"}; }
val() { q "$@" | python3 -c 'import json,sys; r=json.load(sys.stdin)["data"]["result"]; print(r[0]["value"][1] if r else "nothing")'; }
until_true() { local n=$1 what=$2; shift 2; for _ in $(seq 1 "$n"); do if "$@"; then return 0; fi; sleep 1; done; fail "waited $n s for: $what"; }
is() { [ "$(val "$1" "$2")" = "$3" ]; }
count() { curl -s $S/inbox | python3 -c 'import json,sys; print(sum(1 for m in json.load(sys.stdin)["messages"] if m["status"]=="'"$2"'" and m["groupLabels"].get("alertname")=="'"$1"'"))'; }
told() { [ "$(count "$1" "$2")" -ge 1 ]; }
for u in $A $B $R $S; do ready() { curl -sf $u/health/ready >/dev/null; }; until_true 90 "$u" ready; done
curl -s -X POST "$S/faults?clear" >/dev/null; curl -s -X POST "$S/inbox/broken?value=false" >/dev/null; curl -s -X DELETE $S/inbox >/dev/null

until_true 30 "all 24 targets up on a" is $A 'sum(up)' 24
until_true 30 "all 24 targets up on b" is $B 'sum(up)' 24
ok "both servers scrape all 24 targets"

rate_near() { python3 -c "import sys; v='$(val $1 'sum(rate(http_requests_total[20s]))')'; sys.exit(0 if v!='nothing' and 40<float(v)<60 else 1)"; }
until_true 40 "about 50 requests a second on a" rate_near $A; until_true 40 "the same on b" rate_near $B
ok "rate() finds the 50 requests a second that the shop makes"

T=$(date +%s)
one=$(printf 'backup_bytes 123\n' | curl -s --data-binary @- "$A/api/v1/push?job=backup&instance=db&time=$T")
two=$(printf 'backup_bytes 123\n' | curl -s --data-binary @- "$A/api/v1/push?job=backup&instance=db&time=$T")
grep -q '"stored":1' <<<"$one" && grep -q '"duplicate":1' <<<"$two" || fail "push: $one $two"
ok "a push that is repeated is stored once"
code=$(curl -s -o /dev/null -w '%{http_code}' -G $A/api/v1/query --data-urlencode 'query=rate(x)'); [ "$code" = 400 ] || fail "a wrong query should be 400, got $code"

curl -s -X POST "$S/inbox/broken?value=true" >/dev/null
curl -s -X POST "$S/faults?errorRate=0.4" >/dev/null
failing() { [ "$(curl -s $R/metrics | awk '/^router_delivery_failures_total/{print $2}')" -ge 1 ]; }
until_true 60 "a delivery that fails" failing
curl -s -X POST "$S/inbox/broken?value=false" >/dev/null
until_true 90 "the message about errors" told HighErrorRate firing
sleep 5; [ "$(count HighErrorRate firing)" = 1 ] || fail "two servers must make one message, got $(count HighErrorRate firing)"
[ "$(curl -s $R/metrics | awk '/^router_alerts_merged_total/{print $2}')" -ge 1 ] || fail "nothing was merged"
ok "two servers, one message, although the pager was out of order at first"
curl -s -X POST "$S/faults?clear" >/dev/null
until_true 120 "the end of the alert" told HighErrorRate resolved
ok "and one message when it was over"

ID=$(curl -s -X POST $R/api/v1/silences -d '{"match":{"alertname":"TargetDown"},"minutes":5,"by":"smoke","reason":"planned"}' | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])')
curl -s -X POST "$S/faults?down=true" >/dev/null
fires() { curl -s $R/api/v1/alerts | grep -q '"alertname":"TargetDown"'; }
until_true 60 "the router to hear of it" fires; sleep 5
[ "$(count TargetDown firing)" = 0 ] || fail "a silenced alert was told"
curl -s -X DELETE $R/api/v1/silences/$ID
until_true 30 "the message after the silence" told TargetDown firing
curl -s -X POST "$S/faults?clear" >/dev/null
until_true 60 "the end" told TargetDown resolved
ok "a silence holds a message back, and only as long as it lasts"

T=$(( $(date +%s) - 3 )); before=$(val $A 'count_over_time(up{job="shop"}[1m])' $T)
dc kill metrics-a >/dev/null 2>&1; is $B 'up{job="shop"}' 1 || fail "b must go on alone"
dc start metrics-a >/dev/null 2>&1; ready() { curl -sf $A/health/ready >/dev/null; }; until_true 60 "a to come back" ready
after=$(val $A 'count_over_time(up{job="shop"}[1m])' $T); [ "$before" = "$after" ] && [ "$before" -ge 25 ] || fail "samples before the kill: $before, after: $after"
ok "killed with SIGKILL, back with all $after samples of that minute"

has_block() { curl -s $A/api/v1/status/store | grep -q '"resolutionMs":20000'; }
until_true 240 "the first block and its coarse copy" has_block
is $A 'sum(up{job="shop"})' 1 || fail "queries after the cut"
curl -s $A/api/v1/status/store | python3 -c 'import json,sys
b=json.load(sys.stdin)["data"]["blocks"][0]; print("ok: a block of %d samples takes %.2f bytes a sample" % (b["samples"], b["bytes"]/b["samples"]))'
curl -s $A/ | grep -q '<title>Metrics server' || fail "the page is missing"
echo "SMOKE OK"
