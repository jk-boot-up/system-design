#!/usr/bin/env bash
# End-to-end journey on the compose cluster, including a node failure:
#   create/read/delete a paste -> stop a node -> everything still works -> restart it -> it catches up (hints / read repair).
set -euo pipefail
PASTE=${PASTE_SERVICE:-http://localhost:19280}; TOKEN=local-dev-internal-token
COMPOSE="docker compose -f $(dirname "$0")/../../deploy/compose/compose.yaml"
fail() { echo "FAIL: $*" >&2; exit 1; }
wait_for() { for _ in $(seq 1 90); do curl -sf "$1" >/dev/null && return 0; sleep 2; done; fail "$1 not ready"; }
wait_for "$PASTE/actuator/health/readiness"; for p in 19201 19202 19203 19204; do wait_for "http://localhost:$p/actuator/health/readiness"; done
create() { curl -sf -X POST "$PASTE/api/v1/pastes" -H 'Content-Type: application/json' -d "{\"content\":\"$1\",\"language\":\"text\"}"; }
field() { sed -n "s/.*\"$2\":\"\([^\"]*\)\".*/\1/p" <<<"$1"; }

# 1. the basics
r=$(create "hello from the smoke test"); id=$(field "$r" id); tok=$(field "$r" deleteToken)
[ -n "$id" ] && [ -n "$tok" ] || fail "create: $r"
[ "$(curl -sf "$PASTE/api/v1/pastes/$id/raw")" = "hello from the smoke test" ] || fail "raw content"
[ "$(curl -s -o /dev/null -w '%{http_code}' -X DELETE "$PASTE/api/v1/pastes/$id" -H "Authorization: Bearer $tok")" = 204 ] || fail "delete"
[ "$(curl -s -o /dev/null -w '%{http_code}' "$PASTE/api/v1/pastes/$id")" = 404 ] || fail "deleted paste should be 404"
echo "basics ok"

# 2. one node down: writes and reads keep working
$COMPOSE stop kv3 >/dev/null 2>&1; trap '$COMPOSE start kv3 >/dev/null 2>&1 || true' EXIT
ids=()
for i in $(seq 1 20); do
  r=$(create "written while kv3 was down $i") || fail "create $i with kv3 down"; ids+=("$(field "$r" id)")
done
for x in "${ids[@]}"; do curl -sf "$PASTE/api/v1/pastes/$x/raw" >/dev/null || fail "read $x with kv3 down"; done
echo "20 pastes written and read with kv3 down"

# 3. the node returns empty-handed and catches up
$COMPOSE start kv3 >/dev/null 2>&1; trap - EXIT
wait_for "http://localhost:19203/actuator/health/readiness"
count_on_kv3() { local n=0; for x in "${ids[@]}"; do
  curl -sf -H "X-Internal-Token: $TOKEN" "http://localhost:19203/internal/v1/kv/paste:$x" | grep -q "written while" && n=$((n+1)); done; echo $n; }
for _ in $(seq 1 30); do have=$(count_on_kv3); [ "$have" -ge 10 ] && break; sleep 1; done
# kv3 is a replica for about 3 of every 4 keys; hinted handoff has to deliver those without anyone reading them
[ "$have" -ge 10 ] || fail "kv3 caught up on only $have of 20 pastes"
echo "kv3 caught up through hinted handoff: $have of ${#ids[@]} pastes (the rest it is not a replica for)"
echo "SMOKE OK"
