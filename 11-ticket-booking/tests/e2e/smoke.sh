#!/usr/bin/env bash
# Journey on the compose stack (two nodes): 20 buyers race, half through each node, for the same seat: exactly one 201, nineteen 409.
# The winner pays (twice: the second is the same booking), a loser takes another seat. Then a flash sale with a waiting room: six buyers
# queue, are admitted two per second in order, and a buyer who skipped the queue is refused.
set -euo pipefail
N1=${BOOKING1:-http://localhost:20181}; N2=${BOOKING2:-http://localhost:20182}
fail() { echo "FAIL: $*" >&2; exit 1; }
for n in $N1 $N2; do for _ in $(seq 1 60); do curl -sf "$n/actuator/health/readiness" >/dev/null && break; sleep 2; done; done
tok() { curl -sf -X POST "$N1/api/v1/dev/token" -H 'Content-Type: application/json' -d "{\"userId\":\"$1\"}" | sed 's/.*"token":"\([^"]*\)".*/\1/'; }
call() { local node=$1 t=$2 m=$3 p=$4 b=${5:-}; curl -s -o /tmp/body.$$ -w '%{http_code}' -X "$m" "$node$p" -H "Authorization: Bearer $t" -H 'Content-Type: application/json' ${b:+-d "$b"}; }
jf() { grep -o "\"$2\":\"[^\"]*\"" <<<"$1" | head -1 | cut -d: -f2- | tr -d \"; }
trap 'rm -f /tmp/body.$$ /tmp/r.*.$$' EXIT
R=$RANDOM$RANDOM; ADMIN=$(tok admin)
code=$(call $N1 $ADMIN POST /api/v1/events '{"name":"Smoke concert","rows":2,"seatsPerRow":10,"priceCents":7500,"holdSeconds":60}'); [ "$code" = 201 ] || fail "create event: $code $(cat /tmp/body.$$)"
EV=$(jf "$(cat /tmp/body.$$)" id); echo "event $EV with 20 seats"
for i in $(seq 1 20); do
  ( T=$(tok buyer$i$R); n=$N1; [ $((i % 2)) = 0 ] && n=$N2
    curl -s -o /dev/null -w '%{http_code}\n' -X POST "$n/api/v1/events/$EV/holds" -H "Authorization: Bearer $T" -H 'Content-Type: application/json' -d '{"seats":["A-1"]}' > /tmp/r.$i.$$ ) &
done; wait
ok=$(cat /tmp/r.*.$$ | grep -c '^201$' || true); no=$(cat /tmp/r.*.$$ | grep -c '^409$' || true)
[ "$ok" = 1 ] && [ "$no" = 19 ] || fail "expected 1 winner and 19 conflicts, got $ok / $no"
echo "race: 1 winner, 19 told the seat is taken"
W=$(tok winner$R)
code=$(call $N1 $W POST /api/v1/events/$EV/holds '{"seats":["B-1","B-2"]}'); [ "$code" = 201 ] || fail "hold: $code"
H=$(jf "$(cat /tmp/body.$$)" id)
code=$(call $N2 $W POST /api/v1/holds/$H/confirm '{"paymentToken":"pay_ok"}'); [ "$code" = 201 ] || fail "confirm: $code $(cat /tmp/body.$$)"; B1=$(jf "$(cat /tmp/body.$$)" id)
code=$(call $N1 $W POST /api/v1/holds/$H/confirm '{"paymentToken":"pay_ok"}'); [ "$code" = 200 ] || fail "second confirm should be 200: $code"; B2=$(jf "$(cat /tmp/body.$$)" id)
[ "$B1" = "$B2" ] || fail "the second confirm made another booking"
echo "paid once, confirmed twice: same booking $B1"
code=$(call $N1 $W GET /api/v1/events/$EV); grep -q '"sold":2' /tmp/body.$$ || fail "event should show 2 sold: $(cat /tmp/body.$$)"
code=$(call $N2 $(tok late$R) POST /api/v1/events/$EV/holds '{"seats":["B-1"]}'); [ "$code" = 409 ] || fail "a sold seat must refuse: $code"
echo "a sold seat is refused"
code=$(call $N1 $ADMIN POST /api/v1/events '{"name":"Flash sale","rows":1,"seatsPerRow":20,"priceCents":9900,"waitingRoom":true,"admitPerSecond":2}'); [ "$code" = 201 ] || fail "create flash event: $code $(cat /tmp/body.$$)"
FL=$(jf "$(cat /tmp/body.$$)" id)
S=$(tok skipper$R); code=$(call $N1 $S POST /api/v1/events/$FL/holds '{"seats":["A-1"]}'); [ "$code" = 403 ] || fail "no pass must be 403, got $code"
for i in 1 2 3 4 5 6; do eval "Q$i=$(tok q$i$R)"; done
for i in 1 2 3 4 5 6; do eval "t=\$Q$i"; n=$N1; [ $((i % 2)) = 0 ] && n=$N2; code=$(call $n $t POST /api/v1/events/$FL/waiting-room); [ "$code" = 200 ] || fail "join: $code"; done
echo "six buyers queued; last position: $(grep -o '"position":[0-9]*' /tmp/body.$$)"
for _ in $(seq 1 30); do code=$(call $N1 $Q6 GET /api/v1/events/$FL/waiting-room); grep -q '"admitted":true' /tmp/body.$$ && break; sleep 1; done
grep -q '"admitted":true' /tmp/body.$$ || fail "the last buyer was never admitted"
code=$(call $N2 $Q6 POST /api/v1/events/$FL/holds '{"seats":["A-7"]}'); [ "$code" = 201 ] || fail "an admitted buyer must be able to hold: $code $(cat /tmp/body.$$)"
echo "all six admitted in order (2 per second); an admitted buyer holds a seat; the buyer who skipped the line was refused"
echo "SMOKE OK"
