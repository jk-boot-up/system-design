#!/usr/bin/env bash
# The journey of an object through the compose stack: write through one gateway and read through the other, ranges, listing, links, an upload in parts,
# a damaged shard, two dead nodes, the rebuild of a lost one, and the space coming back after deletes.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
wait_ready
B=smoke-$RANDOM$RANDOM

s3 demo PUT "$G1/$B"; expect 200 "create bucket"
head -c 10000000 /dev/urandom > "$TMP/large"; head -c 20000 /dev/urandom > "$TMP/small"
s3 demo PUT "$G1/$B/films/large.bin" -T "$TMP/large"; expect 200 "put large"
s3 demo PUT "$G1/$B/small.bin" -T "$TMP/small"; expect 200 "put small"
s3 demo GET "$G2/$B/films/large.bin"; expect 200 "get large"; cmp "$TMP/body" "$TMP/large" || fail "other bytes came back"
s3 demo GET "$G2/$B/small.bin"; expect 200 "get small"; cmp "$TMP/body" "$TMP/small" || fail "other bytes came back"
echo "ok  written through gateway 1, read through gateway 2, same bytes"

s3 demo GET "$G1/$B/films/large.bin" -H 'Range: bytes=4194300-4194309'; expect 206 "range"
dd if="$TMP/large" bs=1 skip=4194300 count=10 2>/dev/null | cmp - "$TMP/body" || fail "wrong range"
echo "ok  a range across two stripes"

s3 demo GET "$G2/$B?delimiter=%2F"; expect 200 "list"
grep -q '"commonPrefixes":\["films/"\]' "$TMP/body" && grep -q '"key":"small.bin"' "$TMP/body" || fail "listing"
s3 guest GET "$G1/$B/small.bin"; expect 403 "a stranger"
[ "$(curl -s -o /dev/null -w '%{http_code}' "$G1/$B/small.bin")" = 403 ] || fail "an unsigned request must be refused"
s3 demo POST "$G1/$B/small.bin?presign=&expires=60"; expect 200 "presign"
curl -s "$(field url | sed 's/\\u0026/\&/g')" | cmp - "$TMP/small" || fail "the link does not work"
echo "ok  listing, access control, link"

s3 demo PUT "$G1/$B/once" -H 'If-None-Match: *' -T "$TMP/small"; expect 200 "create once"
s3 demo PUT "$G2/$B/once" -H 'If-None-Match: *' -T "$TMP/small"; expect 412 "create twice"
echo "ok  create-only write refuses the late one"

s3 demo POST "$G1/$B/parts.bin?uploads="; expect 200 "start upload"; UP=$(field uploadId)
head -c 5242880 "$TMP/large" > "$TMP/p1"; tail -c +5242881 "$TMP/large" > "$TMP/p2"
s3 demo PUT "$G1/$B/parts.bin?partNumber=1&uploadId=$UP" -T "$TMP/p1"; expect 200 "part 1"; E1=$(field etag)
s3 demo PUT "$G2/$B/parts.bin?partNumber=2&uploadId=$UP" -T "$TMP/p2"; expect 200 "part 2"; E2=$(field etag)
for i in 1 2; do
  s3 demo POST "$G1/$B/parts.bin?uploadId=$UP" -H 'Content-Type: application/json' -d "{\"parts\":[{\"partNumber\":1,\"etag\":\"$E1\"},{\"partNumber\":2,\"etag\":\"$E2\"}]}"; expect 200 "complete"
done
s3 demo GET "$G2/$B/parts.bin"; cmp "$TMP/body" "$TMP/large" || fail "the parts do not make the object"
echo "ok  upload in parts through both gateways, completed twice, one object"

layout "$B" films/large.bin
BLOB=$(field blob); NODES=$(grep -o '"nodes":\[[0-9,]*\]' "$TMP/body" | head -1 | tr -dc '0-9,'); N1=$(echo "$NODES" | cut -d, -f2)
damage "$N1" "$BLOB" 0 1
s3 demo GET "$G1/$B/films/large.bin"; expect 200 "read over damage"; cmp "$TMP/body" "$TMP/large" || fail "damaged bytes were delivered"
sleep 2; wait_repaired 30
s3 admin POST "$G1/_admin/run/scrub"; expect 200 "scrub"
[ "$(grep -o 'corrupt\\":[0-9]*' "$TMP/body" | cut -d: -f2 | sort -u)" = 0 ] || fail "damage is left"
echo "ok  a flipped bit was found by the read, computed away and healed"

compose stop -t 2 node-4 node-6 >/dev/null 2>&1
s3 demo GET "$G1/$B/films/large.bin"; expect 200 "read with two dead nodes"; cmp "$TMP/body" "$TMP/large" || fail "other bytes came back"
s3 demo PUT "$G2/$B/during.bin" -T "$TMP/large"; expect 200 "write with two dead nodes"
echo "ok  two of seven nodes dead: reads and writes go on"
compose start node-6 >/dev/null 2>&1; wait_status 6 UP 30
wait_status 4 LOST 60
sleep 2; wait_repaired 90
layout "$B" films/large.bin
grep -o '"nodes":\[[0-9,]*\]' "$TMP/body" | tr ':,' '\n\n' | grep -q '^\[*4\]*$' && fail "a stripe still points to the lost node"
for k in films/large.bin during.bin; do s3 demo GET "$G2/$B/$k"; cmp "$TMP/body" "$TMP/large" || fail "$k after the rebuild"; done
echo "ok  node 4 given up, its shards rebuilt on the others"
compose start node-4 >/dev/null 2>&1; wait_status 4 UP 30
s3 admin POST "$G1/_admin/audit"; expect 200 "audit"; grep -q '"silent":\[\]' "$TMP/body" || fail "the audit could not ask every node"; [ "$(field orphans)" -gt 0 ] || fail "node 4 came back with old shards, which the audit should remove"
echo "ok  node 4 came back; the audit removed $(field orphans) shards that live elsewhere now"

compose kill gateway-1 >/dev/null 2>&1; compose start gateway-1 >/dev/null 2>&1
s3 demo GET "$G2/$B/small.bin"; expect 200 "the other gateway serves on"
compose kill node-1 >/dev/null 2>&1; compose start node-1 >/dev/null 2>&1
wait_ready
s3 demo GET "$G1/$B/films/large.bin"; cmp "$TMP/body" "$TMP/large" || fail "after kill -9"
echo "ok  a gateway and a node killed hard: nothing lost"

for k in films/large.bin small.bin once parts.bin during.bin; do s3 demo DELETE "$G1/$B/$k"; expect 204 "delete $k"; done
s3 demo GET "$G2/$B/small.bin"; expect 404 "deleted"
s3 demo DELETE "$G1/$B"; expect 204 "delete bucket"
sleep 16
s3 admin POST "$G1/_admin/run/compact"; expect 200 "compact"
echo "ok  deleted, and gone for every gateway at once"
echo "SMOKE PASSED"
