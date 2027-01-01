#!/usr/bin/env bash
# The story of an order book, told on the running stack.
set -euo pipefail
source "$(dirname "$0")/lib.sh"
title() { printf '\n\033[1m== %s ==\033[0m\n' "$1"; }
note() { printf '   %s\n' "$*"; }
SYM=ZNTHL
book() {
  call "$TA" GET "/market/$SYM/book?depth=4" >/dev/null
  python3 - "$body" <<'P'
import json, sys
d = json.load(open(sys.argv[1]))
print("        price     shares  orders")
for l in reversed(d["asks"]): print("   sell %7s %8d %6d  %s" % (l["price"], l["quantity"], l["orders"], "▒" * min(40, l["quantity"])))
print("        ------- last %s" % d["lastPrice"])
for l in d["bids"]: print("   buy  %7s %8d %6d  %s" % (l["price"], l["quantity"], l["orders"], "█" * min(40, l["quantity"])))
P
}
say() { # who, client, side, type, price, quantity
  local t=$TA; [ "$1" = Ben ] && t=$TB
  local c; c=$(call "$t" POST /orders "$(order $((N+$2)) $3 $4 $5 $6 $SYM)")
  if [ "$c" -lt 300 ]; then note "$1: $3 $6 at $5 ($4) -> $(j 'd["status"]') $(j '"".join(" %d@%s" % (f["quantity"], f["price"]) for f in d["fills"])')$(j '" (seen before, same order)" if d["repeated"] else ""')"
  else note "$1: $3 $6 at $5 ($4) -> refused: $(j 'd["code"]')"; fi
}
curl -sf -o /dev/null "$GW/actuator/health/readiness" || { echo "Start the stack first: ./run.sh up" >&2; exit 1; }
wait_for "the history to catch up" history_is_complete
wait_for "a standby in sync" in_sync
OP=$(token 1 true); TA=$(token $ADA false); TB=$(token $BEN false)
for t in "$ADA" "$BEN"; do
  want 200 "$OP" POST /admin/accounts/$t/deposits "{\"reference\":$((N+1)),\"amount\":\"100000.00\"}"
  want 200 "$OP" POST /admin/accounts/$t/deposits "{\"reference\":$((N+2)),\"symbol\":\"$SYM\",\"amount\":\"500\"}"
done
call "$TA" GET /market/$SYM/book >/dev/null; M=$(j 'd["lastPrice"]')
p() { python3 -c "print('%.2f' % ($M + $1/100))"; }

title "Price first, then time"
say Ada 1 SELL LIMIT $(p 3) 10; say Ada 2 SELL LIMIT $(p 1) 10; say Ada 3 SELL LIMIT $(p 2) 10
say Ben 1 BUY LIMIT $(p -2) 12
book

title "One buy goes through three prices"
note "Ben offers up to $(p 3), and still pays the price of each order that waited."
say Ben 2 BUY LIMIT $(p 3) 25
book

title "What the exchange refuses"
say Ben 3 BUY LIMIT $(p 0) 50000
say Ada 4 SELL LIMIT $(p 5) 9000
say Ben 4 BUY LIMIT 650.00 1
say Ben 5 BUY FOK $(p 3) 400
say Ben 6 BUY POST_ONLY $(p 3) 1

title "The same order sent twice"
say Ada 7 SELL LIMIT $(p 4) 3
say Ada 7 SELL LIMIT $(p 4) 3

title "The primary dies"
find_primary; wait_for "both nodes at the same place" same_place
note "$P leads with epoch $(state $PU epoch), command $(state $PU last); $S follows at command $(state $SU last)."
dc kill -s KILL $P >/dev/null 2>&1; T0=$(now)
note "$P is killed with signal 9. At the same moment Ada sends an order:"
say Ada 8 BUY LIMIT $(p -3) 5
note "It took $(( $(now) - T0 )) ms: the standby missed the heartbeats, asked the witness, and leads with epoch $(state $SU epoch)."
say Ada 7 SELL LIMIT $(p 4) 3
note "Nothing that was confirmed is lost."

title "The dead node comes back"
dc start $P >/dev/null 2>&1; wait_for "in sync" in_sync; wait_for "same place" same_place
note "$P replayed its own journal in $(state $PU recoveryMs) ms, fetched the rest from $S, and follows: command $(state $PU last) = $(state $SU last)."
book
tidy "$TA"; tidy "$TB"
printf '\nWatch it live: %s\n' "$GW"
