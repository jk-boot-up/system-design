#!/usr/bin/env bash
# The one command of this system:  ./run.sh up | demo | test | load | down
set -euo pipefail
cd "$(dirname "$0")"
compose() { docker compose -f deploy/compose/compose.yaml "$@"; }
say() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
show() { python3 -c 'import json,sys
d=json.load(sys.stdin); print("   "+"  ".join("%s=%s"%(k,d[k]) for k in sys.argv[1:] if k in d))' "$@"; }

up() {
  compose up -d --build --wait
  echo "Open http://localhost:22181 and http://localhost:22182 side by side: two nodes, one auction. Stop with ./run.sh down"
}

demo() {
  . tests/lib.sh
  curl -sfo /dev/null "$N1/actuator/health/readiness" || { echo "Start the stack first: ./run.sh up"; exit 1; }
  say "Proxy bidding: asha allows 120.00 and pays only what is needed"
  local a; a=$(create seller-sofia '{"title":"Brass telescope","startPrice":5000,"durationSeconds":45}' | field id)
  echo "   asha, node one, maximum 120.00"; bid "$N1" "$a" asha 12000 | show outcome price minimumBid seq
  echo "   ben, node two, maximum 80.00";   bid "$N2" "$a" ben 8000 | show outcome price minimumBid seq
  echo "   chen, node one, maximum 200.00"; bid "$N1" "$a" chen 20000 | show outcome price minimumBid seq
  say "A retry with the same key gets the first answer, on the other node too"
  local k; k=$(key); bid "$N1" "$a" ben 30000 "$k" | show outcome price seq replayed; bid "$N2" "$a" ben 30000 "$k" | show outcome price seq replayed
  say "Forty bidders at the same moment, twenty on each node"
  local hot i; hot=$(create seller-sofia '{"title":"Signed guitar","startPrice":10000,"durationSeconds":600}' | field id)
  for i in $(seq 1 40); do bid "$([ $((i % 2)) = 0 ] && echo "$N1" || echo "$N2")" "$hot" "fan-$i" $((10000 + i * 700)) >/dev/null & done; wait
  state "$N1" "$hot" | show status price leader bidCount seq
  echo "   the history has no gap: $(curl -s "$N2/v1/auctions/$hot/bids?limit=200" | python3 -c 'import json,sys; s=[b["seq"] for b in json.load(sys.stdin)]; print(s==list(range(len(s),0,-1)), "with", len(s), "bids")')"
  say "Anti-sniping: a bid with less than 30 seconds left moves the end"
  sleep 18; echo "   before: $(state "$N1" "$a" | field endsAt)"; bid "$N2" "$a" asha 40000 | show outcome price endsAt
  say "The settlement service is down while the auction ends"
  compose stop settlement >/dev/null 2>&1
  echo "   waiting for the end…"; wait_for 60 is_status "$a" SOLD; state "$N2" "$a" | show status price leader bidCount extensions
  echo "   nobody has been charged yet; the order waits in the outbox"
  compose start settlement >/dev/null 2>&1; wait_for 120 settled "$a" PAID
  curl -s "$SET/internal/v1/settlements/$a" | show buyer amount status attempts chargeId
  say "A winner whose card is refused"
  local d; d=$(create seller-sofia '{"title":"Tin robot","startPrice":1000,"durationSeconds":5}' | field id)
  bid "$N1" "$d" declined-dora 3000 >/dev/null; wait_for 60 is_status "$d" SOLD; wait_for 30 settled "$d" UNPAID
  curl -s "$SET/internal/v1/settlements/$d" | show buyer amount status attempts lastError
  say "What asha was told"
  curl -s "$N1/v1/me/notices" -H "Authorization: Bearer $(token asha)" | python3 -c 'import json,sys
for n in json.load(sys.stdin)[:5]: print("   %-12s %-18s %8.2f" % (n["kind"], n["title"], n["price"]/100))'
}

tests() {
  local s; for s in auction-service settlement-service; do (cd "services/$s" && ./gradlew test -PwithContainers); done
}

loader() { compose --profile load run --rm --no-deps -T loader "$@" 2>&1 | grep -v "^Picked up"; }

load() {
  local t="loader"
  say "One hot auction, up to 64 bids in one transaction"; $t hot 200 20
  say "500 auctions"; $t spread 200 15
  say "1000 viewers of one auction"; $t viewers 1000 10
  say "One hot auction again, one transaction for every bid"
  AUCTION_MAX_BATCH=1 compose up -d --wait auction-1 auction-2 >/dev/null 2>&1; $t hot 200 20
  compose up -d --wait auction-1 auction-2 >/dev/null 2>&1
}

case "${1:-}" in
  up) up ;; demo) demo ;; test) tests ;; load) load ;; down) compose --profile load down -v ;;
  *) sed -n 2p "$0"; exit 64 ;;
esac
