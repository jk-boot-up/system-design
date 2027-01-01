#!/usr/bin/env bash
# The whole journey on the compose stack, with checks. Also tells the story for `./run.sh demo`, because a story that is checked stays true.
# FAILURES=1 (the default) also stops the payment provider and Redis for a moment; both are containers of this project.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); compose="docker compose -f $here/../../deploy/compose/compose.yaml"
N1=${NODE1:-http://localhost:21681}; N2=${NODE2:-http://localhost:21682}; PAY=${PAYMENTS:-http://localhost:21690}
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
fail() { echo "FAIL: $*" >&2; [ -f "$tmp/body" ] && cat "$tmp/body" >&2; exit 1; }
part() { printf '\n== %s\n' "$*"; }
day() { python3 -c "import datetime as d;print(d.date.today()+d.timedelta($1))"; }
j() { python3 -c "import json;d=json.load(open('$tmp/body'));print($1)"; }
token() { curl -sf -X POST "$N1/api/v1/dev/token" -H 'Content-Type: application/json' -d "{\"name\":\"$1\",\"role\":\"${2:-GUEST}\"}" | python3 -c 'import json,sys;print(json.load(sys.stdin)["token"])'; }
# call <expected status> <node> <token> <method> <path> [body] [idempotency key]
call() {
  local want=$1 code; shift
  code=$(curl -s -o "$tmp/body" -w '%{http_code}' -X "$3" "$1$4" -H "Authorization: Bearer $2" -H 'Content-Type: application/json' ${6:+-H "Idempotency-Key: $6"} ${5:+-d "$5"})
  [ "$code" = "$want" ] || fail "$3 $4: expected $want, got $code"
}
for n in "$N1" "$N2"; do for _ in $(seq 1 90); do curl -sf "$n/actuator/health/readiness" >/dev/null && continue 2; sleep 2; done; fail "$n is not ready"; done
R=$RANDOM$RANDOM; STAFF=$(token desk STAFF); IN=$(day 40); MID=$(day 41); OUT=$(day 43)

part "A hotel with three rooms goes on sale"
call 201 "$N1" "$STAFF" POST /api/v1/staff/hotels "{\"name\":\"Smoke House $R\",\"city\":\"Smoketown $R\",\"zone\":\"Europe/Berlin\",\"currency\":\"EUR\"}"; H=$(j 'd["id"]')
call 201 "$N1" "$STAFF" POST "/api/v1/staff/hotels/$H/room-types" '{"name":"Double","sleeps":2,"rooms":3,"basePriceCents":12000,"weekendPct":20}'; T=$(j 'd["id"]')
hold() { echo "{\"roomTypeId\":$T,\"checkIn\":\"$1\",\"checkOut\":\"$2\",\"rooms\":1,\"guests\":2,\"plan\":\"${3:-FLEX}\"}"; }
echo "room type $T, $(j 'd["rooms"]') rooms, from $IN to $OUT"

part "Forty guests want the last three rooms, half of them at each node"
for i in $(seq 1 40); do
  ( t=$(token "racer$i-$R"); n=$N1; [ $((i % 2)) = 0 ] && n=$N2
    curl -s -o /dev/null -w '%{http_code}\n' -X POST "$n/api/v1/reservations" -H "Authorization: Bearer $t" -H 'Content-Type: application/json' -H "Idempotency-Key: race-$R-$i" -d "$(hold "$IN" "$OUT")" > "$tmp/race.$i" ) &
done; wait
won=$(cat "$tmp"/race.* | grep -c '^201$' || true); lost=$(cat "$tmp"/race.* | grep -c '^409$' || true)
[ "$won" = 3 ] && [ "$lost" = 37 ] || fail "expected 3 holds and 37 refusals, got $won and $lost"
echo "3 holds, 37 times SOLD_OUT"
call 409 "$N1" "$(token "late-$R")" POST /api/v1/reservations "$(hold "$MID" "$OUT")" "late-$R-00001"; echo "refused for these nights: $(j '", ".join(d["fullNights"])')"

part "What the same race does without protection (in the laboratory's own tables)"
over=0
for _ in $(seq 1 10); do
  call 200 "$N1" "$STAFF" POST /api/v1/dev/race '{"strategy":"UNPROTECTED","rooms":3,"racers":100,"nights":1}'
  over=$(j 'd["oversold"]'); [ "$over" -gt 0 ] && break
done
[ "$over" -gt 0 ] || fail "the unprotected race never oversold"
echo "UNPROTECTED: $(j 'd["promised"]') guests were promised 3 rooms; the counter says $(j 'd["counter"]')"
for s in PESSIMISTIC OPTIMISTIC CONDITIONAL; do
  call 200 "$N1" "$STAFF" POST /api/v1/dev/race "{\"strategy\":\"$s\",\"rooms\":3,\"racers\":100,\"nights\":1}"
  [ "$(j 'd["promised"]')" = 3 ] || fail "$s promised $(j 'd["promised"]') rooms"
  echo "$s: 3 promised, $(j 'd["refused"]') refused, $(j 'd["retries"]') retries"
done

part "The same request twice is one hold, and paying twice is one payment"
IN2=$(day 50); OUT2=$(day 53); ANNA=$(token "anna-$R")
call 201 "$N1" "$ANNA" POST /api/v1/reservations "$(hold "$IN2" "$OUT2")" "anna-$R-0001"; A=$(j 'd["id"]')
call 200 "$N2" "$ANNA" POST /api/v1/reservations "$(hold "$IN2" "$OUT2")" "anna-$R-0001"; [ "$(j 'd["id"]')" = "$A" ] || fail "a second reservation was made"
call 422 "$N2" "$ANNA" POST /api/v1/reservations "$(hold "$IN2" "$OUT2" SAVER)" "anna-$R-0001"
before=$(curl -sf "$PAY/balance" | tr -dc 0-9)
call 200 "$N1" "$ANNA" POST "/api/v1/reservations/$A/confirm" '{"paymentToken":"pay_ok"}'; TOTAL=$(j 'd["totalCents"]')
call 200 "$N2" "$ANNA" POST "/api/v1/reservations/$A/confirm" '{"paymentToken":"pay_ok"}'
[ $(($(curl -sf "$PAY/balance" | tr -dc 0-9) - before)) = "$TOTAL" ] || fail "the provider took another amount than $TOTAL"
echo "reservation $A is CONFIRMED; the provider took $TOTAL cents once"

part "The money moved, but the answer was lost"
BEN=$(token "ben-$R"); call 201 "$N1" "$BEN" POST /api/v1/reservations "$(hold "$IN2" "$OUT2")" "ben-$R-00001"; B=$(j 'd["id"]')
call 202 "$N1" "$BEN" POST "/api/v1/reservations/$B/confirm" '{"paymentToken":"pay_slow"}'; echo "after 3 seconds without an answer: $(j 'd["status"]')"
for _ in $(seq 1 30); do call 200 "$N2" "$BEN" GET "/api/v1/reservations/$B"; [ "$(j 'd["status"]')" = CONFIRMED ] && break; sleep 1; done
[ "$(j 'd["status"]')" = CONFIRMED ] || fail "the reconciler did not finish the payment"
echo "the reconciler asked the provider: $(j 'd["status"]'), $(j 'd["paymentReference"]')"

part "Cancelling gives the money and the rooms back"
call 200 "$N2" "$ANNA" POST "/api/v1/reservations/$A/cancel"; [ "$(j 'd["refundCents"]')" = "$TOTAL" ] || fail "expected a full refund"
for _ in $(seq 1 20); do call 200 "$N1" "$ANNA" GET "/api/v1/reservations/$A"; [ "$(j 'd["refundState"]')" = DONE ] && break; sleep 1; done
[ "$(j 'd["refundState"]')" = DONE ] || fail "the refund was not paid"
echo "$(j 'd["status"]'), $(j 'd["refundCents"]') cents refunded"

part "Search reads the cache, and a booking removes the old answer"
Q="/api/v1/search?city=Smoketown%20$R&checkIn=$IN2&checkOut=$OUT2"
call 200 "$N1" "$ANNA" GET "$Q"; call 200 "$N1" "$ANNA" GET "$Q"; [ "$(j 'd["nightsFromCache"]')" = 3 ] || fail "the second search should come from the cache"
left=$(j 'd["results"][0]["roomsLeft"]'); call 201 "$N2" "$ANNA" POST /api/v1/reservations "$(hold "$IN2" "$OUT2")" "anna-$R-0002"; C=$(j 'd["id"]')
call 200 "$N1" "$ANNA" GET "$Q"; [ "$(j 'd["results"][0]["roomsLeft"]')" = $((left - 1)) ] || fail "the search is out of date"
echo "rooms left: $left, and after one more hold on the other node: $((left - 1))"

if [ "${FAILURES:-1}" = 1 ]; then
  part "The payment provider is down"
  $compose stop -t 1 payments >/dev/null 2>&1
  call 202 "$N1" "$ANNA" POST "/api/v1/reservations/$C/confirm" '{"paymentToken":"pay_ok"}'; echo "the guest sees $(j 'd["status"]'), and the room stays taken"
  $compose start payments >/dev/null 2>&1
  for _ in $(seq 1 40); do call 200 "$N1" "$ANNA" GET "/api/v1/reservations/$C"; [ "$(j 'd["status"]')" = HELD ] && break; sleep 1; done
  [ "$(j 'd["status"]')" = HELD ] || fail "expected HELD after the provider came back"
  echo "the provider is back and never saw the charge: the key is closed, the guest may pay again"
  call 200 "$N1" "$ANNA" POST "/api/v1/reservations/$C/confirm" '{"paymentToken":"pay_ok"}'; echo "second card: $(j 'd["status"]')"

  part "Redis is down"
  $compose stop -t 1 redis >/dev/null 2>&1
  call 200 "$N1" "$ANNA" GET "$Q"; [ "$(j 'd["nightsFromCache"]')" = 0 ] || fail "the cache should be gone"
  EVA=$(token "eva-$R"); call 201 "$N2" "$EVA" POST /api/v1/reservations "$(hold "$(day 60)" "$(day 61)")" "eva-$R-00001"
  echo "search answers from PostgreSQL and booking goes on"
  $compose start redis >/dev/null 2>&1
fi

part "The books balance"
call 200 "$N1" "$STAFF" GET /api/v1/staff/consistency; [ "$(j 'd["consistent"]')" = True ] || fail "counters and reservations differ"
echo "every counter equals what the reservations add up to"
printf '\nSMOKE OK\n'
