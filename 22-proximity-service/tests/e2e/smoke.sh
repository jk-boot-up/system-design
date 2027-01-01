#!/usr/bin/env bash
# A journey through the running compose stack: search, comparison with PostGIS, a new place that the other node finds, retries, conflicts, a search
# across the 180th meridian, Redis away, and two phones on two nodes. Needs curl and Java 25.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
P1=${PLACES1:-http://localhost:21200}; P2=${PLACES2:-http://localhost:21201}; F1=${FRIENDS1:-http://localhost:21210}; F2=${FRIENDS2:-http://localhost:21211}
compose="docker compose -f $here/../../deploy/compose/compose.yaml"
body=$(mktemp); trap 'rm -f "$body"' EXIT
fail() { echo "FAIL: $* $(head -c 400 "$body")" >&2; exit 1; }
code() { curl -s -m 20 -o "$body" -w '%{http_code}' "$@"; }
want() { local w=$1; shift; local c; c=$(code "$@"); [ "$c" = "$w" ] || fail "expected $w, got $c for $*:"; }
field() { grep -o "\"$1\":[^,}]*" "$body" | head -1 | cut -d: -f2- | tr -d '"'; }
for n in "$P1" "$P2" "$F1" "$F2"; do for _ in $(seq 1 90); do curl -sf "$n/actuator/health/readiness" >/dev/null && break; sleep 2; done; want 200 "$n/actuator/health/readiness"; done

want 200 "$P1/api/v1/index"; echo "index: $(cat "$body")"
want 200 "$P1/api/v1/places/nearby?lat=48.2&lng=11.6&radius=500&limit=3&count=true"; [ "$(field matched)" -gt 0 ] || fail "nobody in the dense city?"
echo "dense city, 500 m: $(field matched) places"
want 200 "$P1/api/v1/places/nearest?lat=23.5&lng=12.0&limit=3"; [ "$(grep -o distanceMetres "$body" | wc -l | tr -d " ")" = 3 ] || fail "the desert has three places within 50 km"
echo "desert: the 3 nearest are found, the first $(field distanceMetres) m away"
for where in "lat=48.2&lng=11.6&radius=2000" "lat=23.5&lng=12&radius=50000" "lat=-16.8&lng=179.99&radius=3000" "lat=89.9&lng=0&radius=20000"; do
  want 200 "$P1/api/v1/compare?$where"; [ "$(field allAgree)" = true ] || fail "the indexes and PostGIS disagree at $where"
done; echo "three indexes and PostGIS agree in the city, the desert, on the 180th meridian and near the pole"

T=$(curl -sf -X POST "$P1/api/v1/dev/token" -H 'Content-Type: application/json' -d '{"user":"ana"}' | cut -d'"' -f4)
K=smoke-$$-$RANDOM; auth=(-H "Authorization: Bearer $T" -H 'Content-Type: application/json'); south=-$((60 + RANDOM % 20)).$RANDOM
new="{\"name\":\"Smoke Test Cafe\",\"category\":\"cafe\",\"lat\":$south,\"lng\":-120}"
want 201 -X POST "$P1/api/v1/places" "${auth[@]}" -H "Idempotency-Key: $K" -d "$new"; id=$(field id)
want 200 -X POST "$P2/api/v1/places" "${auth[@]}" -H "Idempotency-Key: $K" -d "$new"; [ "$(field id)" = "$id" ] || fail "the retry made another place"
echo "created place $id; the retry on the other node returned the same one"
for _ in $(seq 1 50); do want 200 "$P2/api/v1/places/nearby?lat=$south&lng=-120&radius=50&count=true"; [ "$(field matched)" = 1 ] && break; sleep 0.1; done
[ "$(field matched)" = 1 ] || fail "the other node never found the new place"; echo "the other node finds it"
want 200 -X PUT "$P2/api/v1/places/$id" "${auth[@]}" -H 'If-Match: 1' -d "${new/Smoke Test/Renamed}"
want 412 -X PUT "$P1/api/v1/places/$id" "${auth[@]}" -H 'If-Match: 1' -d "$new"; echo "a change based on the old version is refused"
want 401 -X DELETE "$P1/api/v1/places/$id"; want 204 -X DELETE "$P1/api/v1/places/$id" "${auth[@]}"
want 400 "$P1/api/v1/places/nearby?lat=100&lng=0"; [ "$(field code)" = invalid-request ] || fail "no problem details"

$compose pause redis >/dev/null 2>&1; trap '$compose unpause redis >/dev/null 2>&1 || true; rm -f "$body"' EXIT
want 200 "$P1/api/v1/places/nearby?lat=48.2&lng=11.6&radius=500&limit=3&count=true"; [ "$(field matched)" -gt 0 ] || fail "no search without Redis"
$compose unpause redis >/dev/null 2>&1; echo "with Redis frozen, searches still answer"
java "$here/TwoPhones.java" "$F1" "$F2"
echo "SMOKE OK"
