#!/usr/bin/env bash
# Journey on the running compose stack: create a topic over HTTP and refuse bad requests; produce and consume in order; go on at the saved position;
# kill the leader and freeze its successor under load and count what is lost; stop the controller; restart everything and read again.
set -euo pipefail
here="$(cd "$(dirname "$0")/../.." && pwd)"
dc() { docker compose -f "$here/deploy/compose/compose.yaml" "$@"; }
q() { dc exec -T tools queue "$@"; }
fail() { echo "FAIL: $*" >&2; exit 1; }
tmp=$(mktemp -d); trap 'rm -rf "$tmp"; dc unpause >/dev/null 2>&1 || true' EXIT
A1=http://localhost:20511; TOKEN=local-admin-token-0123456789; T="smoke-$RANDOM$RANDOM"
leader() { q topics | awk -v p="$1" '$1 == p { print $3 }'; }
new_leader() { for _ in $(seq 1 60); do l=$(leader "$1"); [ -n "$l" ] && [ "$l" != "$2" ] && [ "$l" != NONE ] && { echo "$l"; return; }; sleep 0.5; done; return 1; }
in_sync() { for _ in $(seq 1 90); do q topics | grep "^$1 " | grep -E 'in sync \[[0-9], [0-9], [0-9]\]' >/dev/null && return; sleep 1; done; fail "$1 did not get back in sync"; }
post() { curl -s -o "$tmp/body" -w '%{http_code}' -X POST "$A1/api/v1/topics" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' -d "$2"; }

for p in 20511 20512 20513; do for _ in $(seq 1 60); do curl -sf "http://localhost:$p/health/ready" >/dev/null && break; sleep 1; done; done
[ "$(post wrong "{\"name\":\"$T\"}")" = 401 ] || fail "a wrong token must be refused"
[ "$(post $TOKEN '{"name":"../etc"}')" = 400 ] || fail "a bad name must be refused"
grep -q '"status":400' "$tmp/body" || fail "no problem details"
body="{\"name\":\"$T\",\"partitions\":2}"              # a variable: bash 3.2 would split the braces inside nested quotes
[ "$(post $TOKEN "$body")" = 201 ] || fail "create: $(cat "$tmp/body")"
[ "$(post $TOKEN "{\"name\":\"$T\"}")" = 409 ] || fail "the same topic twice must be a conflict"
echo "topic created; wrong token, bad name and duplicate refused"

printf 'anna\t1\nben\t1\nanna\t2\nanna\t3\nben\t2\n' | q produce "$T" >/dev/null
q consume "$T" --group g --max 5 --seconds 25 > "$tmp/read" 2>/dev/null
[ "$(grep -o 'anna = .' "$tmp/read" | tr -d '\n')" = "anna = 1anna = 2anna = 3" ] || fail "order of anna: $(cat "$tmp/read")"
# Into files and not into grep: "grep -q" stops reading at the first hit, and then the program before it ends with an error.
printf 'anna\t4\nanna\t5\nanna\t6\n' | q produce "$T" >/dev/null
for n in 4 5 6; do
  q consume "$T" --group g --max 1 --seconds 25 > "$tmp/read" 2>/dev/null
  grep -q "anna = $n" "$tmp/read" || fail "the group did not go on at its position: $(cat "$tmp/read")"
done
q group g > "$tmp/group"; grep -q 'total lag 0' "$tmp/group" || fail "lag should be 0: $(cat "$tmp/group")"
echo "read in order; the group went on where it stopped; lag 0"

check() { cat "$tmp/trial"; grep -q 'failed=0 lost=0 repeated=0 disordered=0' "$tmp/trial" || fail "$1"; }
q create "$T-f" --partitions 1 >/dev/null
L=$(leader "$T-f-0"); q trial "$T-f" --seconds 12 > "$tmp/trial" & t=$!
sleep 4; dc kill -s KILL "broker-$L" >/dev/null 2>&1; N=$(new_leader "$T-f-0" "$L") || fail "no new leader"
wait $t; check "messages were lost when broker $L was killed"; dc start "broker-$L" >/dev/null 2>&1; in_sync "$T-f-0"
echo "leader killed: broker $L -> $N, nothing lost, doubled or out of order"

L=$(leader "$T-f-0"); q trial "$T-f" --seconds 14 > "$tmp/trial" & t=$!
sleep 4; dc pause "broker-$L" >/dev/null 2>&1; N=$(new_leader "$T-f-0" "$L") || fail "no new leader"
sleep 2; dc unpause "broker-$L" >/dev/null 2>&1; wait $t; check "messages were lost when broker $L was frozen"; in_sync "$T-f-0"
echo "leader frozen: broker $L -> $N, the old one gave up, nothing lost"

dc stop controller >/dev/null 2>&1
q trial "$T-f" --seconds 4 > "$tmp/trial"; check "the brokers need the controller for messages"
dc start controller >/dev/null 2>&1
echo "controller stopped: messages kept flowing"

for _ in $(seq 1 30); do curl -sf http://localhost:20510/health/ready >/dev/null && break; sleep 1; done
before=$(curl -s "$A1/metrics" | awk '/^queue_log_end.*'"$T-f"'/ { print $2 }')
dc restart broker-1 broker-2 broker-3 >/dev/null 2>&1; in_sync "$T-f-0"
after=$(curl -s "$A1/metrics" | awk '/^queue_log_end.*'"$T-f"'/ { print $2 }')
[ -n "$before" ] && [ "$before" = "$after" ] || fail "log end was $before before the restart and is $after"
q consume "$T" --group again --max 8 --seconds 25 --quiet > "$tmp/read" 2>/dev/null; grep -q 'read 8' "$tmp/read" || fail "messages missing after the restart"
echo "all brokers restarted: $after messages still there"
echo "SMOKE OK"
