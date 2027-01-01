#!/usr/bin/env bash
# A journey on the compose stack: the map, a route on both nodes, a jam that nobody announces and that the system finds from positions, a closed
# bridge, and a traffic node that dies and comes back.
set -euo pipefail
N1=${NAVIGATION1:-http://localhost:22081}; N2=${NAVIGATION2:-http://localhost:22082}; TR=${TRAFFIC:-http://localhost:22083}; FL=${FLEET:-http://localhost:22084}
TOKEN=${MAPS_OPERATOR_TOKEN:-local-operator-token-not-secret}
here="$(cd "$(dirname "$0")" && pwd)"; compose="docker compose -f $here/../../deploy/compose/compose.yaml"
fail() { echo "FAIL: $*" >&2; exit 1; }
json() { python3 -c "import json,sys; d=json.load(sys.stdin); print($1)"; }
operator() { curl -s -o /dev/null -w '%{http_code}' -X "$1" "$2" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' ${3:+-d "$3"}; }
encode() { python3 -c 'import sys,urllib.parse; print(urllib.parse.quote(sys.argv[1]))' "$1"; }
undo() { [ -n "${MAIN:-}" ] && operator PUT "$FL/sim/jams/$(encode "$MAIN")" '{"factor":1}' > /dev/null; operator DELETE "$TR/api/v1/closures/smoke-works" > /dev/null; true; }
trap undo EXIT
wait_for() { local what=$1 seconds=$2 t=0; shift 2; until "$@"; do t=$((t + 1)); [ $t -ge "$seconds" ] && fail "not within $seconds s: $what"; sleep 1; done; echo "  $what: after $t s"; }

echo "== Both navigation nodes draw the same city"
for n in $N1 $N2 $TR $FL; do t=0; until curl -sf "$n/actuator/health/readiness" > /dev/null; do t=$((t + 1)); [ $t -gt 120 ] && fail "$n is not ready"; sleep 1; done; done
E1=$(curl -sf "$N1/api/v1/map" | json 'd["edition"]'); E2=$(curl -sf "$N2/api/v1/map" | json 'd["edition"]')
[ "$E1" = "$E2" ] || fail "editions differ: $E1 $E2"
MAIN=$(curl -sf "$FL/sim" | json 'd["mainBridge"]'); echo "  $E1, main bridge: $MAIN"
bridge() { curl -sf "$1/api/v1/traffic" | json "[b for b in d['bridges'] if b['name']=='$MAIN'][0]['$2']"; }

echo "== The fleet's positions become live traffic"
measured() { [ "$(curl -sf "$N1/api/v1/traffic" | json 'd["usualSpeedsLearned"] and d["roadsMeasured"] > 0 and d["ageSeconds"] < 30')" = True ]; }
wait_for "live speeds on the first node" 150 measured
flowing() { [ "$(bridge $N1 eastKmh)" -gt 15 ]; }
wait_for "the main bridge is measured and flows" 240 flowing
ENDS=$(curl -sf "$N1/api/v1/map" | json '"from=%f,%f&to=%f,%f" % ([ (b["lat"], b["lon"]-0.004) for b in d["bridges"] if b["name"]=="'"$MAIN"'"][0] + [ (b["lat"], b["lon"]+0.0075) for b in d["bridges"] if b["name"]=="'"$MAIN"'"][0])')
route() { curl -sf "$1/api/v1/routes?$ENDS" | json '"%d s via %s" % (d["routes"][0]["seconds"], ", ".join(s["road"] for s in d["routes"][0]["steps"] if "Bridge" in s["road"]) or "no bridge")'; }
A=$(route $N1); B=$(route $N2); echo "  node one: $A"; echo "  node two: $B"
case $A in *"$MAIN"*) ;; *) fail "the free route should use $MAIN" ;; esac

echo "== A jam that nobody announces"
[ "$(operator PUT "$FL/sim/jams/$(encode "$MAIN")" '{"factor":0.08}')" = 200 ] || fail "jam not set"
jammed() { [ "$(bridge $N1 eastKmh)" -lt 12 ]; }
wait_for "the jam is measured" 240 jammed
moved() { case $(route $1) in *"$MAIN"*) return 1 ;; esac; }
wait_for "the route avoids the bridge on node one" 60 moved $N1
wait_for "and on node two" 30 moved $N2
echo "  now: $(route $N1)"

echo "== The traffic node is killed; routes go on, and it rebuilds what it knew"
$compose kill -s KILL traffic > /dev/null 2>&1
[ "$(curl -s -o /dev/null -w '%{http_code}' "$N1/api/v1/routes?$ENDS")" = 200 ] || fail "routes must not need the traffic node"
BORN=$(date +%s); $compose up -d traffic > /dev/null 2>&1
again() { [ "$(curl -sf "$N1/api/v1/traffic" | json "__import__('time').time() - d['ageSeconds'] > $BORN + 1")" = True ]; }
wait_for "a report of the new process" 120 again
[ "$(bridge $N1 eastKmh)" -lt 15 ] || fail "the jam was forgotten: $(bridge $N1 eastKmh) km/h"
echo "  the bridge is still known to be jammed: $(bridge $N1 eastKmh) km/h"
operator PUT "$FL/sim/jams/$(encode "$MAIN")" '{"factor":1}' > /dev/null

echo "== A closed bridge"
[ "$(curl -s -o /dev/null -w '%{http_code}' -X PUT "$TR/api/v1/closures/smoke-works" -H 'Content-Type: application/json' -d "{\"bridge\":\"$MAIN\",\"reason\":\"works\"}")" = 401 ] || fail "closing needs the operator's token"
code=$(operator PUT "$TR/api/v1/closures/smoke-works" "{\"bridge\":\"$MAIN\",\"reason\":\"works\"}")
[ "$code" = 201 ] || [ "$code" = 409 ] || fail "closure: $code (a closure id is used once; start from a fresh stack)"
if [ "$code" = 201 ]; then closed() { [ "$(bridge $1 closed)" = True ]; }; wait_for "closed on node one" 15 closed $N1; wait_for "closed on node two" 15 closed $N2; moved $N1 || fail "a closed bridge is used"; fi

echo "== Tiles"
[ "$(curl -s -o /dev/null -w '%{http_code} %{content_type}' "$N1/tiles/$E1/10/404/477.mvt")" = "200 application/vnd.mapbox-vector-tile" ] || fail "tile"
echo "OK"
