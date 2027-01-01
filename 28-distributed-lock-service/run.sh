#!/usr/bin/env bash
# The one command for this system:  ./run.sh up | demo | test | load | compare | down
set -euo pipefail
. "$(cd "$(dirname "$0")" && pwd)/tests/e2e/lib.sh"
say() { printf '\n\033[1m== %s\033[0m\n' "$*"; }

up() {
  dc --profile tools build
  dc up -d --wait
  echo "Node $(leader) leads. The cluster is shown at $(url 1)/"
}

demo() {
  local n m t start a b
  a=$(new_id a); b=$(new_id b)
  say "Five nodes, one leader"
  leader >/dev/null
  for n in 1 2 3 4 5; do status "$n"; echo "node $n: $(text role), term $(num term), $(num appliedIndex) entries applied"; done
  n=$(leader)

  say "One holder, and a token that grows"
  open_session "$n" "$a" alice 30000; open_session "$n" "$b" bob 30000
  acquire "$n" "$a" 1 demo/report >/dev/null; t=$(num token); echo "alice asks: $(cat "$BODY")"
  acquire "$n" "$b" 1 demo/report >/dev/null; echo "bob asks:   $(cat "$BODY")"

  say "Bob waits in the queue and gets the lock the moment alice is done"
  ( BODY=/dev/null; sleep 2; release "$n" "$a" demo/report "$t" >/dev/null ) &
  acquire "$n" "$b" 2 demo/report 15000 >/dev/null; echo "bob:        $(cat "$BODY")"
  wait

  say "The leader is killed; the lock stays with bob"
  dc kill -s KILL "lock-$n" >/dev/null 2>&1; start=$(python3 -c 'import time;print(int(time.time()*1000))')
  m=$(leader "$n"); echo "node $n is dead; node $m leads after $(($(python3 -c 'import time;print(int(time.time()*1000))') - start)) ms"
  acquire "$m" "$b" 2 demo/report >/dev/null; echo "bob asks again with the same request number: $(cat "$BODY")"
  dc start "lock-$n" >/dev/null 2>&1

  say "A frozen worker, and a store that trusts the lock alone: thirty pieces disappear"
  "$ROOT/tests/e2e/paused-worker.sh" no
  say "The same freeze, and a store that compares tokens"
  "$ROOT/tests/e2e/paused-worker.sh" yes
}

load() {
  dc run --rm client load "$@"
  say "The leader is killed under load"
  dc run -d --name distributed-lock-service-failover client load --phase failover --seconds 20 >/dev/null 2>&1
  sleep 7; n=$(leader); dc kill -s KILL "lock-$n" >/dev/null 2>&1; echo "node $n killed"
  docker wait distributed-lock-service-failover >/dev/null; docker logs distributed-lock-service-failover; docker rm distributed-lock-service-failover >/dev/null
  dc start "lock-$n" >/dev/null 2>&1
}

compare() {
  dc --profile compare up -d redis >/dev/null 2>&1
  dc run --rm client compare "$@"
  dc --profile compare rm -sf redis >/dev/null 2>&1
}

case "${1:-}" in
  up) up ;;
  demo) demo ;;
  test)
    for s in lock-node lock-client; do ( cd "$ROOT/services/$s" && ./gradlew test -PwithContainers ); done
    if [ -n "$(dc ps -q)" ]; then "$ROOT/tests/e2e/smoke.sh"; else echo "The stack is not up, so the smoke test is left out: ./run.sh up, then ./run.sh test"; fi ;;
  load) shift; load "$@" ;;
  compare) shift; compare "$@" ;;
  down) dc --profile tools --profile compare down -v --remove-orphans ;;
  *) echo "use: ./run.sh up | demo | test | load | compare | down" >&2; exit 64 ;;
esac
