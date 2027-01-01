#!/usr/bin/env bash
# One command for everything:  ./run.sh up | demo | test | load | bench | down
set -euo pipefail
cd "$(dirname "$0")"
compose() { docker compose -f deploy/compose/compose.yaml "$@"; }
say() { printf '\n\033[1m== %s ==\033[0m\n' "$*"; }

demo() {
  . tests/e2e/lib.sh
  wait_ready
  local B=demo-$RANDOM$RANDOM blob nodes victim k
  s3 demo PUT "$G1/$B"; expect 200 "create bucket"
  head -c 8388608 /dev/urandom > "$TMP/film"; echo "a short note" > "$TMP/note"

  say "One object, twelve shards"
  s3 demo PUT "$G1/$B/film.bin" -T "$TMP/film"; expect 200 "put"
  echo "8 MiB went in. Each 4 MiB became 4 data shards and 2 parity shards on 6 of the 7 nodes:"
  layout "$B" film.bin; tr '{' '\n' < "$TMP/body" | grep stripe | sed 's/,"blob.*//; s/"//g; s/^/   /'
  blob=$(field blob); nodes=$(grep -o '"nodes":\[[0-9,]*\]' "$TMP/body" | head -1 | tr -dc '0-9,')

  say "A small object is copied, not cut"
  s3 demo PUT "$G1/$B/note.txt" -T "$TMP/note"; layout "$B" note.txt; tr '{' '\n' < "$TMP/body" | grep stripe | sed 's/,"blob.*//; s/"//g; s/^/   /'

  say "The other gateway sees it at once"
  s3 demo GET "$G2/$B?delimiter=%2F"; tr '{' '\n' < "$TMP/body" | grep '"key"' | cut -c1-90 | sed 's/^/   /'

  say "A disk loses one bit"
  victim=$(echo "$nodes" | cut -d, -f3)
  damage "$victim" "$blob" 0 2
  s3 demo GET "$G1/$B/film.bin"; cmp "$TMP/body" "$TMP/film" && echo "   the reader got the right bytes: checksum failed, shard computed from the others"
  sleep 2; wait_repaired 30; echo "   and the damaged shard has been written anew"

  say "Two nodes die"
  compose stop -t 1 node-4 node-6 >/dev/null 2>&1
  s3 demo GET "$G1/$B/film.bin"; cmp "$TMP/body" "$TMP/film" && echo "   nodes 4 and 6 are off; the object is read from the remaining shards"
  s3 demo PUT "$G2/$B/later.bin" -T "$TMP/film"; expect 200 "put"; echo "   and a new object is still accepted, with 5 of 6 shards and a note to add the last one"

  say "One comes back, the other is given up"
  compose start node-6 >/dev/null 2>&1; wait_status 6 UP 30; echo "   node 6 is back: nothing was copied for it"
  wait_status 4 LOST 60; s3 admin GET "$G1/_admin/repairs"; echo "   node 4 was silent for 20 seconds; shards waiting: $(field waiting)"
  wait_repaired 90; layout "$B" film.bin; echo "   rebuilt; the stripes now lie on:"; grep -o '"nodes":\[[0-9,]*\]' "$TMP/body" | sed 's/^/   /'
  compose start node-4 >/dev/null 2>&1; wait_status 4 UP 30
  s3 admin POST "$G1/_admin/audit"; echo "   node 4 returned with old shards; the audit removed $(field orphans) of them"

  say "How safe is it?"
  s3 admin GET "$G1/_admin/durability"; tr '{' '\n' < "$TMP/body" | grep scheme | tr -d '"}],' | sed 's/^/   /' | sed 's/overhead/  overhead/; s/losesUpTo/  survives/; s/nines/  nines a year/'
  for k in film.bin note.txt later.bin; do s3 demo DELETE "$G1/$B/$k"; done; s3 demo DELETE "$G1/$B"
}

load() {
  trap 'compose start node-4 >/dev/null 2>&1' EXIT
  compose --profile load run --rm -T loader /load/LoadTest.java 2>&1 | while IFS= read -r line; do
    case "$line" in
      "PLEASE STOP"*) compose stop -t 1 node-4 >/dev/null 2>&1 </dev/null ;;
      Picked*) ;;
      *) printf '%s\n' "$line" ;;
    esac
  done
}

case "${1:-}" in
  up)    compose up -d --build; . tests/e2e/lib.sh; wait_ready; echo "ready: http://localhost:21401 and http://localhost:21402" ;;
  demo)  demo ;;
  test)  ( cd services/storage-node && ./gradlew test ); ( cd services/object-gateway && ./gradlew test -PwithContainers ) ;;
  smoke) bash tests/e2e/smoke.sh ;;
  load)  load ;;
  bench) ( cd services/object-gateway && ./gradlew -q benchmark ) ;;
  down)  compose --profile load down -v ;;
  *)     echo "usage: ./run.sh up | demo | test | smoke | load | bench | down"; exit 64 ;;
esac
