#!/usr/bin/env bash
# End-to-end journey against the running compose stack: create -> redirect -> click counted -> delete -> gone.
set -euo pipefail
URL=${URL_SERVICE:-http://localhost:19080}; RED=${REDIRECT_SERVICE:-http://localhost:19081}; CLK=${CLICK_ANALYTICS:-http://localhost:19082}
fail() { echo "FAIL: $*" >&2; exit 1; }
wait_for() { for _ in $(seq 1 90); do curl -sf "$1" >/dev/null && return 0; sleep 2; done; fail "$1 not ready"; }
wait_for "$URL/actuator/health/readiness"; wait_for "$RED/actuator/health/readiness"; wait_for "$CLK/actuator/health/readiness"

created=$(curl -sf -X POST "$URL/api/v1/links" -H 'Content-Type: application/json' -H "Idempotency-Key: smoke-$(date +%s%N)-abcdef" \
  -d '{"target":"https://example.com/a/very/long/path?with=query"}')
key=$(echo "$created" | sed -n 's/.*"key":"\([^"]*\)".*/\1/p'); token=$(echo "$created" | sed -n 's/.*"deleteToken":"\([^"]*\)".*/\1/p')
[ -n "$key" ] && [ -n "$token" ] || fail "create: $created"
echo "created $key"

hdr=$(curl -s -o /dev/null -D - "$RED/$key")
echo "$hdr" | head -1 | grep -q " 302" || fail "expected 302: $hdr"
echo "$hdr" | grep -qi "^location: https://example.com/a/very/long/path?with=query" || fail "wrong Location: $hdr"
echo "redirect ok"
for _ in 1 2 3; do curl -s -o /dev/null "$RED/$key"; done

for _ in $(seq 1 30); do
  total=$(curl -sf "$CLK/api/v1/links/$key/stats" | sed -n 's/.*"total":\([0-9]*\).*/\1/p')
  [ "${total:-0}" -ge 4 ] && break; sleep 1
done
[ "${total:-0}" -ge 4 ] || fail "clicks not counted (total=${total:-none})"
echo "clicks counted: $total"

code=$(curl -s -o /dev/null -w '%{http_code}' -X DELETE "$URL/api/v1/links/$key" -H "Authorization: Bearer $token"); [ "$code" = 204 ] || fail "delete: $code"
for _ in $(seq 1 15); do code=$(curl -s -o /dev/null -w '%{http_code}' "$RED/$key"); [ "$code" = 410 ] && break; sleep 1; done
[ "$code" = 410 ] || fail "expected 410 after delete, got $code"
echo "gone after delete (bounded by the 5 s in-process cache)"
[ "$(curl -s -o /dev/null -w '%{http_code}' "$RED/unknownkey1")" = 404 ] || fail "unknown key should be 404"
echo "SMOKE OK"
