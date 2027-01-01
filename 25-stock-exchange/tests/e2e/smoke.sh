#!/usr/bin/env bash
# A journey over the running stack. Two members trade; the rules hold; an order sent twice is one order; the primary is killed and the exchange goes on with
# every confirmed order; the killed node comes back as the standby.
set -euo pipefail
source "$(dirname "$0")/lib.sh"
wait_for "the gateway" curl -sf -o /dev/null "$GW/actuator/health/readiness"
wait_for "a standby in sync" in_sync
wait_for "the history to catch up" history_is_complete
OP=$(token 1 true); TA=$(token $ADA false); TB=$(token $BEN false)

c=$(call "$TA" GET /market/QFTHR/book); MID=$(j 'd["lastPrice"]'); [ "$(j 'd["halted"]')" = False ] || want 200 "$OP" POST /admin/market/QFTHR/resume
# Whatever rests between our prices from an earlier run is in the way: start from an instrument whose book is quiet around the last price.
P0=$(python3 -c "print('%.2f' % $MID)"); P1=$(python3 -c "print('%.2f' % ($MID+0.01))"); P2=$(python3 -c "print('%.2f' % ($MID+0.02))")
for t in "$ADA" "$BEN"; do
  want 200 "$OP" POST /admin/accounts/$t/deposits "{\"reference\":$((N+1)),\"amount\":\"100000.00\"}"
  want 200 "$OP" POST /admin/accounts/$t/deposits "{\"reference\":$((N+2)),\"symbol\":\"QFTHR\",\"amount\":\"500\"}"
done
want 200 "$OP" POST /admin/accounts/$ADA/deposits "{\"reference\":$((N+1)),\"amount\":\"100000.00\"}"; [ "$(j 'd["repeated"]')" = True ] || fail "a deposit counted twice"
want 403 "$TA" POST /admin/market/QFTHR/halt
echo "accounts $ADA and $BEN are funded; a repeated deposit counted once; a member cannot act as operator"

want 201 "$TA" POST /orders "$(order $((N+1)) SELL LIMIT $P2 10)"; HIGH=$(j 'd["orderId"]')
want 201 "$TA" POST /orders "$(order $((N+2)) SELL LIMIT $P1 10)"; LOW=$(j 'd["orderId"]')
want 201 "$TB" POST /orders "$(order $((N+1)) BUY LIMIT $P2 15)"
[ "$(j 'd["status"]')" = FILLED ] && [ "$(j '[f["quantity"] for f in d["fills"]]')" = "[10, 5]" ] && [ "$(j 'd["fills"][0]["price"]')" = "$P1" ] || fail "the better price must trade first"
SEQ=$(j 'd["eventSeq"]'); BOUGHT=$(j 'd["orderId"]')
want 200 "$TA" GET "/orders/$HIGH?minSeq=$SEQ"; [ "$(j 'd["open"]')" = 5 ] || fail "5 must stay open"
echo "a buy of 15 took 10 at $P1 and then 5 at $P2"

want 200 "$TB" POST /orders "$(order $((N+1)) BUY LIMIT $P2 15)"; [ "$(j 'd["orderId"]')" = "$BOUGHT" ] || fail "the repeated order became another one"
want 422 "$TB" POST /orders "$(order $((N+2)) BUY LIMIT $P0 5000)"; [ "$(j 'd["code"]')" = INSUFFICIENT_FUNDS ] || fail "wrong reason"
want 422 "$TB" POST /orders "$(order $((N+3)) SELL LIMIT $P2 5000)"; [ "$(j 'd["code"]')" = INSUFFICIENT_SHARES ] || fail "wrong reason"
want 422 "$TA" POST /orders "$(order $((N+4)) BUY LIMIT 650.00 1)"; [ "$(j 'd["code"]')" = PRICE_BAND ] || fail "wrong reason"
want 404 "$TB" DELETE /orders/$HIGH
want 200 "$TA" DELETE /orders/$HIGH; want 200 "$TA" DELETE /orders/$HIGH; [ "$(j 'd["repeated"]')" = True ] || fail "cancel twice"
echo "the same order twice is one order; no money, no shares and a typing error are refused; nobody cancels the order of somebody else"

want 200 "$TA" GET "/account?minSeq=$SEQ"; CA=$(j 'd["cash"]'); SA=$(j 'd["shares"]["QFTHR"]')
want 200 "$TB" GET /account; CB=$(j 'd["cash"]'); SB=$(j 'd["shares"]["QFTHR"]')
python3 -c "import sys; from decimal import Decimal as D; sys.exit(0 if D('$CA')+D('$CB')==D('200000.00') and $SA+$SB==1000 and $SB==515 else 1)" || fail "money or shares do not add up: $CA+$CB, $SA+$SB"
want 200 "$TA" GET /market/QFTHR/candles; [ "$(j 'd[-1]["volume"] >= 15')" = True ] || fail "candle"
curl -s -m 2 -N "$GW/api/v1/market/QFTHR/stream" > "$body" || true; grep -q 'event:book' "$body" || fail "the live stream is silent"
echo "money and shares add up after the trades ($CA + $CB); candles and the live stream work"

find_primary; wait_for "both nodes at the same place" same_place
echo "killing $P, which leads with epoch $(state $PU epoch)"
want 201 "$TA" POST /orders "$(order $((N+5)) BUY LIMIT 1.00 7)"; KEPT=$(j 'd["orderId"]')
dc kill -s KILL $P >/dev/null 2>&1; T0=$(now)
C=503; tries=0
while [ "$C" = 503 ] && [ $tries -lt 10 ]; do C=$(call "$TA" POST /orders "$(order $((N+6)) BUY LIMIT 1.01 7)"); tries=$((tries+1)); done
T1=$(now); [ "$C" = 201 ] || [ "$C" = 200 ] || fail "no order after the failover: $C"
[ "$(state $SU role)" = PRIMARY ] || fail "$S did not take over"
echo "$S leads with epoch $(state $SU epoch); an order sent at the moment of the kill was confirmed after $((T1-T0)) ms"
want 200 "$TA" POST /orders "$(order $((N+5)) BUY LIMIT 1.00 7)"; [ "$(j 'd["orderId"]')" = "$KEPT" ] || fail "a confirmed order was lost"
dc start $P >/dev/null 2>&1; wait_for "$P back in sync" in_sync; wait_for "both nodes at the same place" same_place
want 200 "$TA" DELETE /orders/$KEPT
echo "the confirmed order is still there; $P is back as the standby"
tidy "$TA"; tidy "$TB"
echo "SMOKE OK"
