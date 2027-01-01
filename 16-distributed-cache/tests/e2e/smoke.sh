#!/usr/bin/env bash
# A journey on the running compose stack (./run.sh up). Every line that starts with "ok" was checked; anything else ends the script.
set -euo pipefail
A=${API1:-http://127.0.0.1:20621}; B=${API2:-http://127.0.0.1:20622}; KEY='X-Api-Key: local-development-admin-key'
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
fail() { echo "FAIL: $*" >&2; exit 1; }
ok() { echo "ok   $*"; }
get() { curl -s -D "$tmp/h" -o "$tmp/b" -w '%{http_code}' "$1"; }
from() { tr -d '\r' < "$tmp/h" | awk 'tolower($1)=="x-cache:"{print $2}'; }
stat() { curl -s "$1/api/v1/stats" | sed "s/.*\"$2\":\([0-9]*\).*/\1/"; }
loads() { echo $(( $(stat $A loads) + $(stat $B loads) )); }
members() { curl -s $1/api/v1/stats | sed 's/.*"nodes":\[\([^]]*\)\].*/\1/' | tr ',' '\n' | grep -c cache || true; }
wait_members() { for i in $(seq 1 150); do [ "$(members $A)" = "$1" ] && [ "$(members $B)" = "$1" ] && return; sleep 0.2; done; fail "no cluster of $1"; }

wait_members 3; ok "three nodes, one map"
P=$((RANDOM + 10000))
[ "$(get $A/api/v1/products/$P)" = 200 ] && [ "$(from)" = LOADED ] || fail "expected a load, got $(from)"
[ "$(get $B/api/v1/products/$P)" = 200 ] && [ "$(from)" = HIT ] || fail "expected a hit through the other service, got $(from)"
ok "loaded once, a hit through the other service"

code=$(curl -s -o "$tmp/b" -w '%{http_code}' -X PUT $A/api/v1/products/$P -H "$KEY" -H 'Content-Type: application/json' -d '{"name":"Smoke","priceCents":123}')
[ "$code" = 200 ] || fail "PUT gave $code"
get $B/api/v1/products/$P >/dev/null; grep -q '"name":"Smoke"' "$tmp/b" || fail "the other service still shows the old value"
ok "a change is visible through the other service at once"
[ "$(curl -s -o /dev/null -w '%{http_code}' -X PUT $A/api/v1/products/$P -H 'Content-Type: application/json' -d '{"name":"x","priceCents":1}')" = 401 ] || fail "a change without the key must be refused"
ok "a change without the key is refused"

[ "$(get $A/api/v1/products/88$P)" = 404 ] || fail "expected 404"; [ "$(get $B/api/v1/products/88$P)" = 404 ] && [ "$(from)" = HIT ] || fail "the absence was not cached"
ok "a product that does not exist costs one query"

before=$(loads); Q=$((P + 1))
curl -s -Z --parallel-immediate --parallel-max 60 -o /dev/null "$A/api/v1/products/$Q?n=[1-30]" -o /dev/null "$B/api/v1/products/$Q?n=[1-30]"
[ $(( $(loads) - before )) = 1 ] || fail "60 requests made $(( $(loads) - before )) queries"
ok "60 requests at the same moment on two services: one query"

curl -s -Z --parallel-max 20 -o /dev/null "$A/api/v1/products/[60001-60300]"; sleep 1
docker kill distributed-cache-cache-2-1 >/dev/null
bad=$(curl -s -Z --parallel-max 20 -o /dev/null -w '%{http_code}\n' "$A/api/v1/products/[60001-60300]" | grep -vc '^200$' || true)
[ "$bad" = 0 ] || fail "$bad of 300 requests failed while the node was dying"
wait_members 2; before=$(loads)
curl -s -Z --parallel-max 20 -o /dev/null "$A/api/v1/products/[60001-60300]"
[ $(( $(loads) - before )) -le 5 ] || fail "after the failover $(( $(loads) - before )) of 300 had to be loaded again"
ok "a node was killed: no failed request, and $(( $(loads) - before )) of 300 values were lost"
R=$((P + 2)); curl -s -o /dev/null -X PUT $B/api/v1/products/$R -H "$KEY" -H 'Content-Type: application/json' -d '{"name":"While down","priceCents":5}'
get $A/api/v1/products/$R >/dev/null; grep -q 'While down' "$tmp/b" || fail "a change with two nodes"
docker start distributed-cache-cache-2-1 >/dev/null; wait_members 3
for i in $(seq 1 50); do n=$(curl -s http://127.0.0.1:20612/cluster | sed 's/.*"entries":\([0-9]*\).*/\1/'); [ "${n:-0}" -gt 100 ] && break; sleep 0.2; done
[ "$n" -gt 100 ] || fail "the node that came back has $n entries"
ok "it came back empty and was filled with $n entries"
curl -s http://127.0.0.1:20611/metrics | grep -q '^cache_hits_total' || fail "no metrics"; ok "metrics"
echo "SMOKE PASSED"
