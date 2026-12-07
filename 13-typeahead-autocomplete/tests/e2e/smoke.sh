#!/usr/bin/env bash
# Journey on the compose stack (two nodes behind an nginx edge cache): eight users search "smoke latte" and five "smoke latte art" (through both
# nodes); counts are flushed and both nodes rebuild their tries; suggestions agree on both nodes and are ranked by popularity; the edge answers
# the second request for a prefix from cache (MISS then HIT); a conditional request gets 304; a blocked word vanishes after a rebuild;
# a user who repeats a query is counted once.
set -euo pipefail
N1=${SUGGEST1:-http://localhost:20381}; N2=${SUGGEST2:-http://localhost:20382}; EDGE=${EDGE:-http://localhost:20380}
fail() { echo "FAIL: $*" >&2; exit 1; }
for n in $N1 $N2; do for _ in $(seq 1 60); do curl -sf "$n/actuator/health/readiness" >/dev/null && break; sleep 2; done; done
tok() { curl -sf -X POST "$N1/api/v1/dev/token" -H 'Content-Type: application/json' -d "{\"userId\":\"$1\"}" | sed 's/.*"token":"\([^"]*\)".*/\1/'; }
search() { curl -s -o /dev/null -w '%{http_code}' -X POST "$1/api/v1/searches" -H "Authorization: Bearer $2" -H 'Content-Type: application/json' -d "{\"q\":\"$3\"}"; }
texts() { grep -o '"text":"[^"]*"' <<<"$1" | cut -d: -f2- | tr -d '"' | paste -sd, -; }
R=$RANDOM$RANDOM; P="smoke$R"; ADMIN=$(tok admin)
for i in $(seq 1 8); do n=$N1; [ $((i % 2)) = 0 ] && n=$N2; [ "$(search $n $(tok u$i$R) "$P latte")" = 202 ] || fail "search $i"; done
for i in $(seq 1 5); do n=$N2; [ $((i % 2)) = 0 ] && n=$N1; [ "$(search $n $(tok v$i$R) "$P Latte  ART")" = 202 ] || fail "search art $i"; done
U=$(tok repeat$R); for _ in 1 2 3; do search $N1 $U "$P repeated" >/dev/null; done
echo "13 users searched through both nodes; one user repeated a query 3 times"
for _ in 1 2; do for n in $N1 $N2; do curl -sf -X POST "$n/api/v1/admin/rebuild" -H "Authorization: Bearer $ADMIN" >/dev/null; done; done
a=$(curl -sf "$N1/api/v1/suggest?q=$P"); b=$(curl -sf "$N2/api/v1/suggest?q=$P")
[ "$(texts "$a")" = "$P latte,$P latte art" ] || fail "node 1 suggestions: $(texts "$a")"
[ "$(texts "$a")" = "$(texts "$b")" ] || fail "nodes disagree: $(texts "$a") vs $(texts "$b")"
echo "both nodes suggest, in popularity order: $(texts "$a")  (the repeated query, counted once, is below the minimum)"
h1=$(curl -sf -D - -o /dev/null "$EDGE/api/v1/suggest?q=$P%20l" | tr -d '\r'); h2=$(curl -sf -D - -o /dev/null "$EDGE/api/v1/suggest?q=$P%20l" | tr -d '\r')
grep -qi "x-cache: MISS" <<<"$h1" || fail "first request through the edge should be a MISS: $h1"; grep -qi "x-cache: HIT" <<<"$h2" || fail "second should be a HIT: $h2"
echo "edge: first request MISS (a node answered), second HIT (no node touched)"
etag=$(grep -i '^etag:' <<<"$h1" | cut -d' ' -f2-)
code=$(curl -s -o /dev/null -w '%{http_code}' -H "If-None-Match: $etag" "$N1/api/v1/suggest?q=$P%20l"); [ "$code" = 304 ] || fail "conditional request should be 304, got $code"
echo "conditional request with the ETag: 304 Not Modified"
curl -sf -X POST "$N1/api/v1/admin/blocked" -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' -d '{"term":"art"}' >/dev/null
for n in $N1 $N2; do curl -sf -X POST "$n/api/v1/admin/rebuild" -H "Authorization: Bearer $ADMIN" >/dev/null; done
c=$(curl -sf "$N2/api/v1/suggest?q=$P"); [ "$(texts "$c")" = "$P latte" ] || fail "after blocking 'art': $(texts "$c")"
curl -sf -X DELETE "$N1/api/v1/admin/blocked/art" -H "Authorization: Bearer $ADMIN" >/dev/null
echo "blocked word removed its suggestion on the other node too"
echo "SMOKE OK"
