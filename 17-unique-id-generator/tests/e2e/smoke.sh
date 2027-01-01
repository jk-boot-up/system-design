#!/usr/bin/env bash
# A journey on the running compose stack: identifiers from two nodes, a wrong clock, a lost database, a killed node. Exits with 1 at the first surprise.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"; lab_clock $A 0; lab_clock $B 0; dc unpause postgres > /dev/null 2>&1 || true' EXIT
ok() { echo "  ok  $*"; }
fail() { echo "FAIL  $*" >&2; exit 1; }
is() { [ "$1" = "$2" ] || fail "$3: got '$1', expected '$2'"; ok "$3"; }

quietly() { "$@" > "$tmp/out" 2>&1 || { cat "$tmp/out" >&2; fail "$*"; }; }      # silent when it works, and only then

echo "Two nodes, no duplicate"
wait_code 200 60 $A/actuator/health/readiness; wait_code 200 60 $B/actuator/health/readiness
wa=$(curl -s $A/v1/node | field worker); wb=$(curl -s $B/v1/node | field worker)
[ -n "$wa" ] && [ -n "$wb" ] && [ "$wa" != "$wb" ] || fail "worker numbers: '$wa' and '$wb'"; ok "worker numbers $wa and $wb"
for n in 1 2 3 4 5 6 7 8; do
  (for i in 1 2 3 4 5 6 7 8 9 10; do new $A snowflake 1000 | ids; done > "$tmp/a$n") & (for i in 1 2 3 4 5 6 7 8 9 10; do new $B snowflake 1000 | ids; done > "$tmp/b$n") &
done; wait
is "$(cat "$tmp"/[ab]* | sort -u | wc -l | tr -d ' ')" 160000 "160000 identifiers from 16 parallel callers are all different"
sort -n -c "$tmp/a1"; ok "one caller sees them grow"

echo "What an identifier says"
id=$(new $A snowflake | ids)
is "$(curl -s "$A/v1/ids/$id" | field worker)" "$wa" "the worker number is in it"
at=$(curl -s "$A/v1/ids/$id" | field time)
low=$(curl -s "$A/v1/boundaries?at=$at" | field lowestId); [ "$low" -le "$id" ] || fail "boundary $low is above $id"; ok "the boundary of its millisecond lies below it"
pc=$(curl -s "$A/v1/ids/$id/public-code" | field code)
is "$(curl -s -H "X-Operator-Key: $KEY" "$B/v1/public-codes/$pc" | field id)" "$id" "the other node reads the public code $pc"
is "$(code "$B/v1/public-codes/$pc")" 403 "without the operator key it does not"

echo "Number series"
s="smoke-$(date +%s)"
is "$(code -X PUT -H "X-Operator-Key: $KEY" -H 'Content-Type: application/json' -d '{"startAt":1}' "$A/v1/series/$s")" 201 "series $s is created"
is "$(curl -s -X POST "$A/v1/series/$s/numbers" | ids)" 1 "the node that asks first starts at 1"
is "$(curl -s -X POST "$B/v1/series/$s/numbers" | ids)" 1001 "the other node starts at 1001"
is "$(code -X POST "$A/v1/series/not-there/numbers")" 404 "an unknown series is not found"

echo "A clock that goes back"
before=$(new $A snowflake | ids)
lab_clock $A -40;    after=$(new $A snowflake | ids); [ "$after" -gt "$before" ] || fail "order lost"; ok "40 ms back: identifiers still grow"
lab_clock $A -5000;  is "$(new $A snowflake | field type)" urn:problem:ids:clock-behind "5 s back: refused"
is "$(code -X POST $B/v1/ids/snowflake)" 200 "the other node is not affected"
lab_clock $A 3600000; is "$(new $A snowflake | field type)" urn:problem:ids:window-ended "1 hour ahead: refused as well"
lab_clock $A 0;      later=$(new $A snowflake | ids); [ "$later" -gt "$after" ] || fail "order lost"; ok "with the right time it goes on"

echo "The database freezes"
quietly dc pause postgres
is "$(code -X POST "$A/v1/ids/snowflake?count=100")" 200 "identifiers go on from the reserved window"
is "$(code -X POST "$A/v1/series/$s/numbers?count=500")" 200 "numbers go on from the local range"
wait_code 503 40 -X POST $A/v1/ids/snowflake; is "$(new $A snowflake | field type)" urn:problem:ids:window-ended "when the window ends the node refuses"
is "$(code -X POST $A/v1/ids/uuid7)" 200 "UUID version 7 needs no database"
is "$(code $A/actuator/health/readiness)" 200 "the node stays in the load balancer"
quietly dc unpause postgres
wait_code 200 40 -X POST $A/v1/ids/snowflake; ok "it recovers by itself"
wait_code 200 40 -X POST $B/v1/ids/snowflake

echo "A node dies"
last=$(new $B snowflake 1000 | ids | tail -1)
node=$(dc ps -q id-2); quietly docker kill "$node"; quietly docker start "$node"
wait_code 200 90 -X POST $B/v1/ids/snowflake
first=$(new $B snowflake | ids); [ "$first" -gt "$last" ] || fail "after the restart $first is not above $last"; ok "after the restart it goes on above the last identifier"
is "$(code -X POST "$B/v1/series/$s/numbers")" 200 "and takes a new range: $(curl -s -X POST "$B/v1/series/$s/numbers" | ids)"
echo "smoke test passed"
