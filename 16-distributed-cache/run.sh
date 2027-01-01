#!/usr/bin/env bash
# The one command of this system.
#   ./run.sh up          build the images and start three cache nodes, two catalogue services and PostgreSQL
#   ./run.sh demo        tell the story: hits, a stampede, a hot key, a killed node, a bigger cluster
#   ./run.sh test        unit and cluster tests, and those with containers
#   ./run.sh load        load on the cluster, on one hot key, on the HTTP service, and through the death of a node
#   ./run.sh bench       eviction policies on the same traces, the ring, and the store alone
#   ./run.sh yardstick   one node beside Redis, measured with redis-benchmark (stop the stack before)
#   ./run.sh down        stop everything and remove its data
set -euo pipefail
cd "$(dirname "$0")"
export COMPOSE_PARALLEL_LIMIT=${COMPOSE_PARALLEL_LIMIT:-1}
C="docker compose -f deploy/compose/compose.yaml --profile grow --profile load"
API1=http://127.0.0.1:20621; API2=http://127.0.0.1:20622
say() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }
field() { sed "s/.*\"$1\":\"\{0,1\}\([^,\"}]*\).*/\1/"; }
source_of() { curl -s -o /dev/null -D - "$1" | tr -d '\r' | awk 'tolower($1)=="x-cache:"{print $2}'; }
loads() { echo $(( $(curl -s $API1/api/v1/stats | field loads) + $(curl -s $API2/api/v1/stats | field loads) )); }
nodes() { curl -s $API1/api/v1/stats | sed 's/.*"nodes":\[\([^]]*\)\].*/\1/'; }
wait_ready() {
  for u in $API1/actuator/health/readiness $API2/actuator/health/readiness http://127.0.0.1:20611/health/ready http://127.0.0.1:20612/health/ready http://127.0.0.1:20613/health/ready; do
    for i in $(seq 1 120); do curl -sf "$u" >/dev/null && continue 2; sleep 1; done
    echo "not ready: $u" >&2; $C logs --tail 30 >&2; exit 1
  done
}
wait_nodes() { for i in $(seq 1 100); do [ "$(nodes | tr ',' '\n' | grep -c cache)" = "$1" ] && return; sleep 0.2; done; echo "the cluster did not get $1 nodes" >&2; exit 1; }
stampede() { # product, protection: 60 requests at the same moment, half on each service
  local before after; before=$(loads)
  curl -s -Z --parallel-immediate --parallel-max 60 -o /dev/null "$API1/api/v1/products/$1?protection=$2&n=[1-30]" -o /dev/null "$API2/api/v1/products/$1?protection=$2&n=[1-30]"
  after=$(loads); echo $((after - before))
}

case "${1:-help}" in
  up)
    $C build cache-1 catalog-1
    docker compose -f deploy/compose/compose.yaml up -d
    wait_ready
    say "Ready"; note "catalogue: $API1/api/v1/products/1 and $API2/api/v1/products/1"
    note "nodes: http://127.0.0.1:20611/cluster (also 20612, 20613), metrics at /metrics" ;;
  demo)
    wait_ready; P=$((RANDOM % 40000 + 1000))
    say "A miss, then a hit, from both services"
    note "product $P through the one service:   $(source_of $API1/api/v1/products/$P)"
    note "the same through the other service: $(source_of $API2/api/v1/products/$P)"
    say "Where the key lives"
    note "$(curl -s $API1/api/v1/products/$P/location)"
    note "Every client computes this from the same map; no server is asked."
    say "A change reaches every reader"
    change='{"name":"Changed at '$(date +%T)'","priceCents":4200}'
    changed=$(curl -s -X PUT $API1/api/v1/products/$P -H 'X-Api-Key: local-development-admin-key' -H 'Content-Type: application/json' -d "$change")
    note "changed: $changed"
    source=$(source_of $API2/api/v1/products/$P)
    note "read through the other service: $(curl -s $API2/api/v1/products/$P | field name) ($source)"
    say "Sixty buyers want a product that is not cached"
    note "without protection: $(stampede $((P + 1)) none) queries on the database"
    note "one per process:    $(stampede $((P + 2)) local) queries"
    note "with leases:        $(stampede $((P + 3)) leased) query"
    say "A product that does not exist"
    note "asked twice: $(source_of $API1/api/v1/products/9999$P), then $(source_of $API1/api/v1/products/9999$P). The absence is cached too."
    say "A key that everybody wants"
    near=$(curl -s $API1/api/v1/stats | field near); shared=$(curl -s $API1/api/v1/stats | field shared)
    curl -s -Z --parallel-max 40 -o /dev/null "$API1/api/v1/products/$P?n=[1-30000]"
    note "30,000 reads of one product through one service:"
    note "$(( $(curl -s $API1/api/v1/stats | field near) - near )) answered from its own memory, $(( $(curl -s $API1/api/v1/stats | field shared) - shared )) joined a request on its way, the rest asked $(curl -s $API1/api/v1/products/$P/location | field owner)"
    say "The owner of the key is killed"
    OWNER=$(curl -s $API1/api/v1/products/$P/location | field owner)
    before=$(loads); docker kill distributed-cache-"$OWNER"-1 >/dev/null
    note "$OWNER is dead. Reading at once: $(source_of "$API1/api/v1/products/$P?protection=leased") (answered by the copy)"
    wait_nodes 2; note "the map now has: $(nodes)"
    note "new owner: $(curl -s $API1/api/v1/products/$P/location | field owner); database queries for this product: $(( $(loads) - before ))"
    say "It comes back empty and is filled again"
    $C start "$OWNER" >/dev/null 2>&1; wait_nodes 3; sleep 2
    note "the map has: $(nodes); $OWNER holds $(curl -s http://127.0.0.1:2061${OWNER#cache-}/cluster | field entries) entries"
    say "The cluster grows"
    curl -s -Z --parallel-max 40 -o /dev/null "$API1/api/v1/products/[50001-51000]"
    $C up -d --no-build cache-4 >/dev/null 2>&1; wait_nodes 4; sleep 2; before=$(loads)
    note "cache-4 took over $(curl -s http://127.0.0.1:20614/cluster | field entries) entries"
    curl -s -Z --parallel-max 40 -o /dev/null "$API2/api/v1/products/[50001-51000]"
    note "1,000 products read again after the move: $(( $(loads) - before )) queries on the database"
    say "It shrinks again, in order"
    $C stop cache-4 >/dev/null 2>&1; wait_nodes 3; before=$(loads)
    curl -s -Z --parallel-max 40 -o /dev/null "$API1/api/v1/products/[50001-51000]?protection=leased"
    note "the same 1,000 after cache-4 left: $(( $(loads) - before )) queries" ;;
  test)
    services/test.sh -PwithContainers ;;
  load)
    wait_ready
    for part in cache hotkey http; do say "Load: $part"; $C run --rm --no-deps -T load $part 2>/dev/null; done
    say "Load while a node dies (after 5 s) and comes back (after 12 s)"
    ( sleep 8; docker kill distributed-cache-cache-2-1 >/dev/null; sleep 7; docker start distributed-cache-cache-2-1 >/dev/null ) &
    SECONDS_TO_RUN=22 $C run --rm --no-deps -T load watch 2>/dev/null; wait ;;
  bench)
    ( cd services/cache-node && ./gradlew --console=plain -q installDist )
    L="services/cache-node/build/install/cache-node/lib/*"
    java -Xmx700m -cp "$L" com.jkbootup.cache.ring.RingBench; echo
    java -Xmx700m -cp "$L" com.jkbootup.cache.store.EvictionBench; echo
    java -Xmx700m -XX:+UseSerialGC -cp "$L" com.jkbootup.cache.store.StoreBench ;;
  yardstick)
    Y="docker compose -f deploy/compose/yardstick.yaml"; trap '$Y down -v >/dev/null 2>&1' EXIT
    $Y up -d; sleep 6
    for warm in 1 2; do for host in ours redis; do for pipeline in 1 16; do
      n=300000; [ $pipeline = 16 ] && n=2000000
      [ $warm = 2 ] && say "$host, 50 connections, pipeline $pipeline, values of 400 bytes"
      out=$($Y exec -T tool redis-benchmark -h $host -p 7000 -a local-development-password -t set,get -n $n -c 50 -P $pipeline -r 100000 -d 400 -q 2>/dev/null | tr '\r' '\n' | grep 'per second' || true)
      [ $warm = 2 ] && echo "$out"
    done; done; done; true ;;
  down) $C down -v --remove-orphans ;;
  *) sed -n '2,10p' "$0" | sed 's/^# //' ;;
esac
