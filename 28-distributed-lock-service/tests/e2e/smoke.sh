#!/usr/bin/env bash
# A journey on the running stack: one holder at a time, a queue, repeated messages, a killed leader, a full restart, a lease that ends, a watch on
# a follower, access rights, and a frozen worker with and without fencing.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
A=$(new_id a); B=$(new_id b); L=smoke/$RANDOM$RANDOM

n=$(leader) || fail "no leader"
echo "node $n leads"
f=$((n % 5 + 1))
open_session "$n" "$A" alice 30000; open_session "$n" "$B" bob 30000
[ "$(acquire "$n" "$A" 1 "$L")" = 200 ] || fail "alice cannot take the lock"; t=$(num token)
[ "$(acquire "$n" "$B" 1 "$L")" = 409 ] || fail "bob must be refused"; [ "$(text owner)" = alice ] || fail "the holder should be named"
[ "$(acquire "$n" "$A" 1 "$L")" = 200 ] && [ "$(num token)" = "$t" ] || fail "a repeated acquire must bring the same token"
echo "one holder: alice has token $t, bob is refused, a repeated request brings the same token"

[ "$(call "$f" GET "/v1/locks/$L")" = 421 ] && [ "$(num leader)" = "$n" ] || fail "a follower must name the leader"
curl -sN -m 12 "$(url "$f")/v1/watch?prefix=$L" -H "Authorization: Bearer $TOKEN" > "$BODY.watch" & w=$!
sleep 1
( curl -s -m 30 -X POST "$(url "$n")/v1/locks/$L/acquire" -H "Authorization: Bearer $TOKEN" -d "{\"session\":\"$B\",\"request\":2,\"waitMs\":20000}" > "$BODY.wait" ) & q=$!
for _ in $(seq 1 50); do call "$n" GET "/v1/locks/$L" >/dev/null; [ "$(num waiting)" = 1 ] && break; sleep 0.1; done
[ "$(release "$n" "$A" "$L" "$t")" = 200 ] || fail "release"
wait $q; grep -q "\"token\":$((t + 1))" "$BODY.wait" || fail "bob should have token $((t + 1)): $(cat "$BODY.wait")"
release "$n" "$A" "$L" "$t" >/dev/null; grep -q '"released":false' "$BODY" || fail "a repeated release must not free bob's lock"
wait $w || true; grep -q '"released"' "$BODY.watch" && grep -q "\"token\":$((t + 1))" "$BODY.watch" || fail "the watch on node $f missed events: $(cat "$BODY.watch")"
rm -f "$BODY.watch" "$BODY.wait"
echo "queue: bob waited and got token $((t + 1)); a watch on follower $f saw both events"

dc kill -s KILL "lock-$n" >/dev/null 2>&1
m=$(leader "$n") || fail "no new leader"
[ "$(acquire "$m" "$B" 2 "$L")" = 200 ] && [ "$(num token)" = "$((t + 1))" ] || fail "bob's lock must survive the leader"
echo "leader killed: node $m leads, bob still holds the lock"
dc start "lock-$n" >/dev/null 2>&1

dc kill -s KILL lock-1 lock-2 lock-3 lock-4 lock-5 >/dev/null 2>&1; dc start lock-1 lock-2 lock-3 lock-4 lock-5 >/dev/null 2>&1
m=$(leader) || fail "no leader after a full restart"
[ "$(acquire "$m" "$B" 2 "$L")" = 200 ] && [ "$(num token)" = "$((t + 1))" ] || fail "bob's lock must survive a power cut"
echo "all five killed and started: the lock is still there"

S=$(new_id s); open_session "$m" "$S" sleepy 2000
[ "$(acquire "$m" "$S" 1 "$L/short")" = 200 ] || fail "short lease"
open_session "$m" "$A" alice 30000
[ "$(acquire "$m" "$A" 5 "$L/short" 10000)" = 200 ] || fail "alice should get the lock when the lease is over"
echo "a lease of 2 seconds without renewal: the lock passed on after $(num waitedMs) ms"

[ "$(TOKEN=local-billing-token call "$m" GET /v1/locks/payroll/run)" = 403 ] || fail "billing must not see payroll"
[ "$(TOKEN=wrong call "$m" GET /v1/locks)" = 401 ] || fail "a wrong token must be refused"
echo "access rights hold"

"$ROOT/tests/e2e/paused-worker.sh" no | tee "$BODY.p"; grep -q 'The stock is 150' "$BODY.p" || fail "without fencing the update should have been lost"
"$ROOT/tests/e2e/paused-worker.sh" yes | tee "$BODY.p"; grep -q 'The stock is 180' "$BODY.p" || fail "with fencing the stock must be right"
rm -f "$BODY.p"
echo "SMOKE OK"
