#!/usr/bin/env bash
# Journey on the compose stack (two feed nodes, celebrity threshold 3): follow, post on one node, read on the other, pagination,
# a celebrity's post pulled at read time, and the feed surviving a Redis flush.
set -euo pipefail
N1=${FEED1:-http://localhost:19781}; N2=${FEED2:-http://localhost:19782}
fail() { echo "FAIL: $*" >&2; exit 1; }
for n in $N1 $N2; do for _ in $(seq 1 60); do curl -sf "$n/actuator/health/readiness" >/dev/null && break; sleep 2; done; done
tok() { curl -sf -X POST "$1/api/v1/dev/token" -H 'Content-Type: application/json' -d "{\"userId\":\"$2\"}" | sed 's/.*"token":"\([^"]*\)".*/\1/'; }
api() { local node=$1 t=$2 m=$3 p=$4 b=${5:-}; curl -sf -X "$m" "$node$p" -H "Authorization: Bearer $t" -H 'Content-Type: application/json' ${b:+-d "$b"}; }
ids() { grep -o '"body":"[^"]*"' <<<"$1" | sed 's/"body":"//; s/"//' | paste -sd, -; }
R=$RANDOM$RANDOM; ALICE=alice$R; BOB=bob$R; STAR=star$R
TA=$(tok $N1 $ALICE); TB=$(tok $N2 $BOB); TS=$(tok $N1 $STAR)
api $N1 $TA POST /api/v1/follows "{\"followee\":\"$BOB\"}" >/dev/null
api $N1 $TA GET /api/v1/feed >/dev/null            # opens alice's timeline
for i in 1 2 3 4 5; do api $N2 $TB POST /api/v1/posts "{\"body\":\"bob-$i\"}" >/dev/null; done
sleep 1
page=$(api $N1 $TA GET "/api/v1/feed?limit=3"); [ "$(ids "$page")" = "bob-5,bob-4,bob-3" ] || fail "first page: $(ids "$page")"
cursor=$(sed -n 's/.*"nextCursor":"\([^"]*\)".*/\1/p' <<<"$page"); [ -n "$cursor" ] || fail "no cursor"
page2=$(api $N2 $TA GET "/api/v1/feed?limit=3&cursor=$cursor"); [ "$(ids "$page2")" = "bob-2,bob-1" ] || fail "second page: $(ids "$page2")"
echo "posted on node 2, read on node 1, newest first, paginated"
# three fans make the star a celebrity (threshold 3): the star's post is pulled at read time, not pushed
for f in f1 f2 f3; do t=$(tok $N1 $f$R); api $N1 $t POST /api/v1/follows "{\"followee\":\"$STAR\"}" >/dev/null; done
api $N1 $TA POST /api/v1/follows "{\"followee\":\"$STAR\"}" >/dev/null
api $N1 $TS POST /api/v1/posts '{"body":"star-1"}' >/dev/null
[ "$(ids "$(api $N2 $TA GET /api/v1/feed)")" = "star-1,bob-5,bob-4,bob-3,bob-2,bob-1" ] || fail "celebrity post missing or out of order"
api $N1 $TA GET "/api/v1/users/$STAR" | grep -q '"celebrity":true' || fail "star should be a celebrity"
echo "celebrity post merged in at read time"
docker compose -f "$(dirname "$0")/../../deploy/compose/compose.yaml" exec -T redis redis-cli flushall >/dev/null
[ "$(ids "$(api $N1 $TA GET /api/v1/feed)")" = "star-1,bob-5,bob-4,bob-3,bob-2,bob-1" ] || fail "feed differs after a Redis flush"
echo "feed identical after Redis was flushed (rebuilt from PostgreSQL)"
echo "SMOKE OK"
