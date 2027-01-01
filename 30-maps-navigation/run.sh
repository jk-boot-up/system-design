#!/usr/bin/env bash
# ./run.sh up | demo | test | load | down
set -euo pipefail
cd "$(dirname "$0")"
compose="docker compose -f deploy/compose/compose.yaml"
N1=http://localhost:22081; TR=http://localhost:22083; FL=http://localhost:22084; TOKEN=local-operator-token-not-secret
json() { python3 -c "import json,sys; d=json.load(sys.stdin); $1"; }
ready() { for u in $N1 http://localhost:22082 $TR $FL; do t=0; until curl -sf "$u/actuator/health/readiness" > /dev/null; do t=$((t + 1)); [ $t -gt 120 ] && { echo "$u is not ready"; exit 1; }; sleep 1; done; done; }
case "${1:-help}" in
  up)
    $compose build -q navigation-1
    $compose up -d --wait postgres kafka      # first the stores: seven programs that start at once fight for the processors
    $compose up -d; ready
    echo "The map: $N1    The second node: http://localhost:22082"; echo "Next: ./run.sh demo" ;;
  demo)
    ready
    ends=$(curl -sf $N1/api/v1/map | json 'l={p["kind"]:p for p in d["landmarks"]}; print("from=%f,%f&to=%f,%f" % (l["harbour"]["lat"], l["harbour"]["lon"], l["airport"]["lat"], l["airport"]["lon"]))')
    echo; echo "── A route, and what it cost to find ──"
    curl -sf "$N1/api/v1/routes?$ends&alternatives=2" | json '
for r in d["routes"]: print("  %d min, %.1f km, via %s" % (round(r["seconds"]/60), r["metres"]/1000, " and ".join(r["via"])))
print("  %d junctions looked at, %.0f microseconds of search, traffic: %s" % (d["junctionsLookedAt"], d["searchMicros"], d["traffic"]["state"]))
for s in d["routes"][0]["steps"][:6]: print("   ", s["text"], "(%d m)" % s["metres"])'
    echo; echo "── The same trip, five searches ──"
    curl -sf "$N1/api/v1/routes/compare?$ends" | json '
for m in d["methods"]: print("  %-14s %7d junctions %9.0f microseconds   %d s" % (m["name"], m["junctionsLookedAt"], m["micros"], m["seconds"]))'
    main=$(curl -sf $FL/sim | json 'print(d["mainBridge"])'); path=$(python3 -c 'import sys,urllib.parse; print(urllib.parse.quote(sys.argv[1]))' "$main")
    speed() { curl -sf $N1/api/v1/traffic | json "print([b for b in d['bridges'] if b['name']=='$main'][0]['eastKmh'])"; }
    jam() { curl -sf -X PUT "$FL/sim/jams/$path" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d "{\"factor\":$1}" > /dev/null; }
    across=$(curl -sf $N1/api/v1/map | json "b=[b for b in d['bridges'] if b['name']=='$main'][0]; print('from=%f,%f&to=%f,%f' % (b['lat'], b['lon']-0.004, b['lat'], b['lon']+0.0075))")
    show() { curl -sf "$N1/api/v1/routes?$across" | json 'r=d["routes"][0]; print("    route: %d s over %s" % (r["seconds"], ", ".join(s["road"] for s in r["steps"] if "Bridge" in s["road"]) or "no bridge"))'; }
    echo; echo "── A jam on $main that nobody announces ──"
    for i in $(seq 1 60); do [ "$(speed)" -gt 15 ] && break; sleep 3; done
    echo "  measured before: $(speed) km/h"; show
    jam 0.08; echo "  the cars on the bridge now crawl; the navigation is told nothing"
    for i in $(seq 1 24); do sleep 5; s=$(speed); echo "  after $((i * 5)) s: $s km/h"; [ "$s" -lt 10 ] && break; done
    sleep 2; show; jam 1; echo "  the jam is lifted again"
    echo; echo "── Predicted and real arrivals of the simulated drivers ──"
    curl -sf $TR/api/v1/trips/accuracy | json 'print("  %d trips, mean error %s %%, nine of ten within %s %%" % (d["trips"], d["meanAbsoluteErrorPercent"], d["p90AbsoluteErrorPercent"]))'
    echo; echo "Look at it: $N1" ;;
  test) (cd services/maps-service && ./gradlew test -PwithContainers) && bash tests/e2e/smoke.sh ;;
  load) java tests/performance/Load.java "${@:2}" ;;
  down) $compose down -v ;;
  *) echo "./run.sh up | demo | test | load | down" ;;
esac
