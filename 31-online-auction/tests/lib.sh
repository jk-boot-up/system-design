# Helpers for the demo and the smoke test. Works with bash 3.2.
N1=http://localhost:22181; N2=http://localhost:22182; SET=http://localhost:22183
field() { python3 -c 'import json,sys
try: d=json.load(sys.stdin)
except ValueError: sys.exit(0)          # no answer yet, for example while a service starts
for k in sys.argv[1].split("."): d=d[int(k)] if isinstance(d,list) else d.get(k)
print(d)' "$1"; }
key() { python3 -c 'import uuid; print(uuid.uuid4())'; }
token() { curl -sf -X POST "$N1/v1/dev/tokens" -H 'Content-Type: application/json' -d "{\"user\":\"$1\"}" | field token; }
create() { # seller, json
  curl -s -X POST "$N1/v1/auctions" -H "Authorization: Bearer $(token "$1")" -H "Idempotency-Key: $(key)" -H 'Content-Type: application/json' -d "$2"; }
bid() { # node, auction, user, maximum in cents, key (optional)
  curl -s -X POST "$1/v1/auctions/$2/bids" -H "Authorization: Bearer $(token "$3")" -H "Idempotency-Key: ${5:-$(key)}" -H 'Content-Type: application/json' -d "{\"maxAmount\":$4}"; }
state() { curl -s "$1/v1/auctions/$2"; }
wait_for() { # seconds, command...: until it succeeds
  local left=$(( $1 * 2 )); shift
  until "$@"; do left=$((left - 1)); [ "$left" -gt 0 ] || return 1; sleep 0.5; done; }
is_status() { [ "$(state "$N1" "$1" | field status)" = "$2" ]; }
settled() { [ "$(curl -s "$SET/internal/v1/settlements/$1" | field status)" = "$2" ]; }
