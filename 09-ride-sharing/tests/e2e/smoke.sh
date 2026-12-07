#!/usr/bin/env bash
# Journey on the compose stack (two nodes): three drivers report positions through node 1, a rider requests through node 2; the nearest
# driver is offered the trip, declines; the next accepts; the trip is started and completed; the driver is then free for the next rider.
set -euo pipefail
N1=${RIDE1:-http://localhost:19981}; N2=${RIDE2:-http://localhost:19982}
fail() { echo "FAIL: $*" >&2; exit 1; }
for n in $N1 $N2; do for _ in $(seq 1 60); do curl -sf "$n/actuator/health/readiness" >/dev/null && break; sleep 2; done; done
tok() { curl -sf -X POST "$N1/api/v1/dev/token" -H 'Content-Type: application/json' -d "{\"userId\":\"$1\"}" | sed 's/.*"token":"\([^"]*\)".*/\1/'; }
api() { local node=$1 t=$2 m=$3 p=$4 b=${5:-}; curl -sf -X "$m" "$node$p" -H "Authorization: Bearer $t" -H 'Content-Type: application/json' ${b:+-d "$b"}; }
jf() { grep -o "\"$2\":\"[^\"]*\"" <<<"$1" | head -1 | cut -d: -f2- | tr -d \"; }
R=$RANDOM$RANDOM; LAT=19.07; LON=72.87          # central Mumbai
D1=d1$R; D2=d2$R; D3=d3$R; RIDER=rider$R; RIDER2=rider2$R
T1=$(tok $D1); T2=$(tok $D2); T3=$(tok $D3); TR=$(tok $RIDER); TR2=$(tok $RIDER2)
api $N1 $T1 PUT /api/v1/drivers/me/location "{\"lat\":19.0715,\"lon\":72.87,\"available\":true}" >/dev/null     # about 550 m
api $N1 $T2 PUT /api/v1/drivers/me/location "{\"lat\":19.0750,\"lon\":72.87,\"available\":true}" >/dev/null     # about 940 m
api $N1 $T3 PUT /api/v1/drivers/me/location "{\"lat\":19.2000,\"lon\":72.87,\"available\":true}" >/dev/null     # about 14 km: out of range
trip=$(api $N2 $TR POST /api/v1/rides "{\"pickup\":{\"lat\":$LAT,\"lon\":$LON},\"dropoff\":{\"lat\":19.10,\"lon\":72.90}}")
id=$(jf "$trip" id); [ "$(jf "$trip" driverId)" = "$D1" ] || fail "nearest driver should be $D1: $trip"
echo "offered to the nearest driver ($D1), surge $(grep -o '"surge":[0-9.]*' <<<"$trip" | cut -d: -f2)"
[ -z "$(api $N1 $T3 GET /api/v1/drivers/me/offer)" ] || fail "the far driver must have no offer"
api $N2 $T1 POST /api/v1/trips/$id/decline >/dev/null
[ "$(jf "$(api $N2 $TR GET /api/v1/trips/$id)" driverId)" = "$D2" ] || fail "declined offer should go to $D2"
echo "declined, re-offered to the next driver ($D2); the driver 14 km away was never considered"
api $N1 $T2 POST /api/v1/trips/$id/accept >/dev/null; api $N1 $T2 POST /api/v1/trips/$id/start >/dev/null
done_=$(api $N1 $T2 POST /api/v1/trips/$id/complete); [ "$(jf "$done_" status)" = COMPLETED ] || fail "not completed: $done_"
echo "completed: fare $(grep -o '"finalCents":[0-9]*' <<<"$done_" | cut -d: -f2) cents"
api $N1 $T2 PUT /api/v1/drivers/me/location "{\"lat\":19.0750,\"lon\":72.87,\"available\":true}" >/dev/null
trip2=$(api $N2 $TR2 POST /api/v1/rides "{\"pickup\":{\"lat\":$LAT,\"lon\":$LON},\"dropoff\":{\"lat\":19.10,\"lon\":72.90}}")
[ "$(jf "$trip2" status)" = OFFERED ] || fail "driver should be free again: $trip2"
echo "SMOKE OK"
