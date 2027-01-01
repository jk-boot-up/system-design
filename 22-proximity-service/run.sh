#!/usr/bin/env bash
# The one command for this system. Needs Docker, Java 25 and curl.
#   ./run.sh up      build and start the stack (about 2.0 GB of memory at most)
#   ./run.sh demo    the story in the terminal; starts the stack when needed
#   ./run.sh test    all tests, also those with containers
#   ./run.sh load    a minute of load on both services
#   ./run.sh down    stop the stack and delete its data
set -euo pipefail
cd "$(dirname "$0")"
compose="docker compose -f deploy/compose/compose.yaml"
P1=http://localhost:21200; P2=http://localhost:21201; F1=http://localhost:21210; F2=http://localhost:21211
say() { printf '\n\033[1m== %s ==\033[0m\n%s\n\n' "$1" "$2"; }
table() { python3 -c '
import json, sys
d = json.load(sys.stdin)
print("  %-10s %8s %8s %8s %10s" % ("index", "found", "opened", "checked", "microsec."))
for w in d["ways"]: print("  %-10s %8d %8s %8s %10.1f" % (w["index"], w["matched"], w["cells"] or "-", w["checked"] or "-", w["micros"]))
print("  same answer from all:", "yes" if d["allAgree"] else "NO")'; }
compare() { for _ in 1 2 3; do curl -sf "$P1/api/v1/compare?$1" >/dev/null; done; curl -sf "$P1/api/v1/compare?$1" | table; }

case "${1:-help}" in
  up)
    $compose up -d --build
    printf 'waiting for the nodes'
    for n in $P1 $P2 $F1 $F2; do for _ in $(seq 1 120); do curl -sf "$n/actuator/health/readiness" >/dev/null 2>&1 && break; printf .; sleep 2; done; curl -sf "$n/actuator/health/readiness" >/dev/null || { echo " $n did not start: $compose logs"; exit 1; }; done
    echo " ready"; echo "Cell explorer: $P1" ;;
  demo)
    curl -sf $P1/actuator/health/readiness >/dev/null 2>&1 && curl -sf $F2/actuator/health/readiness >/dev/null 2>&1 || "$0" up
    say "Dense city, two kilometres" "One question to three hand-written indexes and to PostGIS. 'checked' is the number of distances computed: the work an index should save."
    compare 'lat=48.2&lng=11.6&radius=2000'
    say "Empty desert, fifty kilometres" "Nearly nothing to find. The quadtree keeps one large leaf here; the others look into empty ranges."
    compare 'lat=23.5&lng=12&radius=50000'
    say "A city cut by the 180th meridian" "Longitude jumps from 180 to -180 in the middle of the circle. A plain comparison of degrees would lose half of the answer."
    compare 'lat=-16.8&lng=179.99&radius=3000'
    say "Close to the pole" "Geohash cells become thin slices here, so that index gives up and checks everything. Cells on a cube do not care."
    compare 'lat=89.9&lng=0&radius=20000'
    say "A new place on one node, found on the other" "The second node reads committed changes from the table twice a second."
    T=$(curl -sf -X POST $P1/api/v1/dev/token -H 'Content-Type: application/json' -d '{"user":"ana"}' | cut -d'"' -f4)
    curl -sf -X POST $P1/api/v1/places -H "Authorization: Bearer $T" -H 'Content-Type: application/json' -H "Idempotency-Key: demo-$(date +%s)" -d '{"name":"Lighthouse Bakery","category":"cafe","lat":-61.5,"lng":-120.25}'; echo
    for i in $(seq 1 100); do curl -sf "$P2/api/v1/places/nearby?lat=-61.5&lng=-120.25&radius=100" | grep -q Lighthouse && { echo "found on the other node at question $i"; break; }; sleep 0.05; done
    say "Redis freezes" "The names of the places come from the database then; searches go on."
    $compose pause redis >/dev/null 2>&1; trap '$compose unpause redis >/dev/null 2>&1 || true' EXIT
    curl -sf -o /dev/null -w 'while the cache was asked: %{time_total} s\n' "$P1/api/v1/places/nearby?lat=48.2&lng=11.6&radius=500"
    curl -sf -o /dev/null -w 'the next one leaves it out: %{time_total} s\n' "$P1/api/v1/places/nearby?lat=48.2&lng=11.6&radius=500"
    $compose unpause redis >/dev/null 2>&1; trap - EXIT
    say "Two phones on two nodes" "Mara and Ilo see each other move, until Mara wants less, and then nothing."
    java tests/e2e/TwoPhones.java $F1 $F2
    echo; echo "See the cells on a map: $P1" ;;
  test)
    for s in places-service friends-service; do ( cd services/$s && ./gradlew test -PwithContainers --console=plain ); done ;;
  load)
    loader() { $compose --profile load run --rm --no-deps -T loader "$@" 2>&1 | grep -v '^Picked up'; }
    loader places http://places-1:8080,http://places-2:8080 32 25
    loader friends http://friends-1:8080,http://friends-2:8080 "${PHONES:-1000}" 10 25 ;;
  down) $compose --profile load down -v ;;
  *) sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//' ;;
esac
