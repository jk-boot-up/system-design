# Shared by run.sh and smoke.sh: small helpers around curl and docker compose. Works with bash 3.2.
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
TOKEN=${LOCK_TOKEN:-local-operations-token}
BODY=$(mktemp); trap 'rm -f "$BODY"' EXIT
dc() { docker compose -f "$ROOT/deploy/compose/compose.yaml" "$@"; }
url() { echo "http://127.0.0.1:2180$1"; }
fail() { echo "FAIL: $*" >&2; [ -s "$BODY" ] && cat "$BODY" >&2; exit 1; }
text() { sed -n "s/.*\"$1\":\"\([^\"]*\)\".*/\1/p" "$BODY"; }
num() { sed -n "s/.*\"$1\":\([0-9][0-9]*\).*/\1/p" "$BODY"; }
status() { curl -s -m 2 -o "$BODY" "$(url "$1")/v1/status"; }

# call NODE METHOD PATH [JSON]: prints the HTTP status, leaves the answer in $BODY
call() { curl -s -m 70 -o "$BODY" -w '%{http_code}' -X "$2" "$(url "$1")$3" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' ${4:+-d "$4"}; }

# The number of the node that leads now; waits up to 30 seconds. An argument is a node to leave out.
leader() {
  local i n
  for i in $(seq 1 150); do
    for n in 1 2 3 4 5; do
      [ "$n" = "${1:-}" ] && continue
      if status "$n" && grep -q '"role":"leader"' "$BODY" && grep -q '"ready":true' "$BODY"; then echo "$n"; return 0; fi
    done
    sleep 0.2
  done
  return 1
}
open_session() { local c; c=$(call "$1" PUT "/v1/sessions/$2" "{\"owner\":\"$3\",\"ttlMs\":$4}"); [ "$c" = 201 ] || [ "$c" = 200 ] || fail "open session: $c"; }
acquire() { call "$1" POST "/v1/locks/$4/acquire" "{\"session\":\"$2\",\"request\":$3,\"waitMs\":${5:-0}}"; }
release() { call "$1" POST "/v1/locks/$3/release" "{\"session\":\"$2\",\"token\":$4}"; }
new_id() { echo "$1-$RANDOM$RANDOM$RANDOM-0000000000" | cut -c1-40; }
