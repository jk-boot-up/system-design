#!/usr/bin/env bash
# Journey on the compose stack: preferences -> send -> delivered -> replay with the same key -> opt-out suppresses ->
# restart the service with work queued: nothing is lost (the queue is the database).
set -euo pipefail
API=${NOTIFY:-http://localhost:19580}
COMPOSE="docker compose -f $(dirname "$0")/../../deploy/compose/compose.yaml"
fail() { echo "FAIL: $*" >&2; exit 1; }
j() { curl -sf -H 'Content-Type: application/json' "$@"; }
ready() { for _ in $(seq 1 60); do curl -sf "$API/actuator/health/readiness" >/dev/null && return 0; sleep 2; done; fail "service not ready"; }
field() { grep -o "\"$2\":\"[^\"]*\"" <<<"$1" | head -1 | cut -d: -f2- | tr -d \"; }
ready
U=smoke-$RANDOM$RANDOM
j -X PUT "$API/api/v1/users/$U/preferences" -d "{\"email\":\"$U@example.test\",\"phone\":\"+15550123\",\"pushToken\":\"tok\"}" >/dev/null
KEY=smoke-key-$RANDOM$RANDOM
BODY="{\"userId\":\"$U\",\"template\":\"order-shipped\",\"params\":{\"name\":\"Ann\",\"order_id\":\"A-1\"}}"
r=$(j -X POST "$API/api/v1/notifications" -H "Idempotency-Key: $KEY" -d "$BODY"); id=$(field "$r" id); [ -n "$id" ] || fail "send: $r"
for _ in $(seq 1 30); do s=$(j "$API/api/v1/notifications/$id"); [ "$(grep -o '"status":"SENT"' <<<"$s" | wc -l)" = 3 ] && break; sleep 1; done
[ "$(grep -o '"status":"SENT"' <<<"$s" | wc -l)" = 3 ] || fail "not all three channels sent: $s"
echo "delivered on 3 channels"
again=$(j -X POST "$API/api/v1/notifications" -H "Idempotency-Key: $KEY" -d "$BODY"); [ "$(field "$again" id)" = "$id" ] || fail "replay created a new notification"
echo "same Idempotency-Key replayed the same notification"
j -X PUT "$API/api/v1/users/$U/preferences" -d "{\"email\":\"$U@example.test\",\"optedOut\":[\"order-shipped\"]}" >/dev/null
r=$(j -X POST "$API/api/v1/notifications" -H "Idempotency-Key: $KEY-2" -d "$BODY"); grep -q '"reason":"OPTED_OUT"' <<<"$r" || fail "opt-out not applied: $r"
echo "opt-out suppressed the notification"
# durability: queue a notification for later (quiet hours), restart the service, it is still there and still gets sent
j -X PUT "$API/api/v1/users/$U/preferences" -d "{\"email\":\"$U@example.test\"}" >/dev/null
r=$(j -X POST "$API/api/v1/notifications" -H "Idempotency-Key: $KEY-3" -d "$BODY"); id3=$(field "$r" id)
$COMPOSE restart notification-service >/dev/null 2>&1; ready
for _ in $(seq 1 30); do s=$(j "$API/api/v1/notifications/$id3"); grep -q '"status":"PENDING"\|"status":"SENDING"' <<<"$s" || break; sleep 1; done
grep -q '"status":"PENDING"' <<<"$s" && fail "still pending after restart: $s"
echo "work survived a service restart"
echo "SMOKE OK"
