#!/usr/bin/env bash
# A journey through the running compose stack: two nodes, a proxy bid, a retry, live events, an extension, one ending, one payment.
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; . "$here/../lib.sh"
compose() { docker compose -f "$here/../../deploy/compose/compose.yaml" "$@"; }
passed=0; failed=0
check() { if [ "$2" = "$3" ]; then passed=$((passed + 1)); echo "  ok    $1"; else failed=$((failed + 1)); echo "  FAIL  $1: expected '$3', got '$2'"; fi; }
holds() { local what=$1; shift; if "$@"; then check "$what" yes yes; else check "$what" no yes; fi; }

echo "Both nodes are ready"
holds "node one" wait_for 90 curl -sfo /dev/null "$N1/actuator/health/readiness"
holds "node two" wait_for 90 curl -sfo /dev/null "$N2/actuator/health/readiness"
holds "settlement" wait_for 90 curl -sfo /dev/null "$SET/actuator/health/readiness"

echo "Bids on two nodes are one order"
A=$(create seller-sofia '{"title":"Brass telescope","startPrice":5000,"durationSeconds":14}' | field id)
events=$(mktemp); curl -sN "$N2/v1/auctions/$A/live" > "$events" & viewer=$!
sleep 1
K=$(key)
R=$(bid "$N1" "$A" asha 12000 "$K"); check "asha leads at the start price" "$(echo "$R" | field outcome)/$(echo "$R" | field price)" "LEADING/5000"
R=$(bid "$N2" "$A" ben 8000);        check "ben is outbid at once" "$(echo "$R" | field outcome)/$(echo "$R" | field price)" "OUTBID_AT_ONCE/8100"
R=$(bid "$N1" "$A" chen 20000);      check "chen takes the lead" "$(echo "$R" | field outcome)/$(echo "$R" | field price)" "LEADING/12500"
R=$(bid "$N2" "$A" asha 12000 "$K"); check "asha's retry gets the first answer" "$(echo "$R" | field seq)/$(echo "$R" | field replayed)" "1/True"
R=$(bid "$N1" "$A" ben 9000);        check "a low bid is refused with a code" "$(echo "$R" | field code)/$(echo "$R" | field minimumBid)" "TOO_LOW/13000"
check "three bids counted" "$(state "$N2" "$A" | field bidCount)" 3
check "a bid with little time left moved the end" "$(state "$N2" "$A" | field extensions | sed 's/[1-9][0-9]*/yes/')" yes

echo "The end comes once, and then the payment"
holds "sold" wait_for 60 is_status "$A" SOLD
holds "paid" wait_for 20 settled "$A" PAID
check "the price is the auction's price" "$(curl -s "$SET/internal/v1/settlements/$A" | field amount)" 12500
R=$(bid "$N2" "$A" ben 90000); check "a late bid is refused" "$(echo "$R" | field code)" ENDED
wait_for 5 grep -q "event: ended" "$events"
check "the viewer on the other node saw the end" "$(grep -c 'event: ended' "$events")" 1
check "no secret in the live events" "$(grep -c '20000\|asha\|chen' "$events")" 0
kill "$viewer" 2>/dev/null; wait "$viewer" 2>/dev/null; rm -f "$events"
notice() { curl -s "$N1/v1/me/notices" -H "Authorization: Bearer $(token "$1")" | grep -q "\"$2\""; }
holds "asha was told of being outbid" wait_for 5 notice asha OUTBID
holds "chen was told of the win" wait_for 5 notice chen WON

echo "Settlement is down when an auction ends"
compose stop settlement >/dev/null 2>&1
B=$(create seller-sofia '{"title":"Tin robot","startPrice":1000,"durationSeconds":5}' | field id)
bid "$N1" "$B" ben 3000 >/dev/null
holds "it ends all the same" wait_for 60 is_status "$B" SOLD
compose start settlement >/dev/null 2>&1
holds "the order arrives after the restart" wait_for 120 settled "$B" PAID

echo "Redis is down"
compose stop redis >/dev/null 2>&1
C=$(create seller-sofia '{"title":"Wall map","startPrice":1000,"durationSeconds":300}' | field id)
events=$(mktemp); curl -sN "$N2/v1/auctions/$C/live" > "$events" & viewer=$!
sleep 1
check "bids go on" "$(bid "$N1" "$C" asha 3000 | field outcome)" LEADING
holds "the viewer on the other node hears of it within the re-read" wait_for 6 grep -q '^id: 1$' "$events"
kill "$viewer" 2>/dev/null; wait "$viewer" 2>/dev/null; rm -f "$events"
compose start redis >/dev/null 2>&1

echo "$passed passed, $failed failed"
[ "$failed" -eq 0 ]
