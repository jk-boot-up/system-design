#!/usr/bin/env bash
# The one command of this system.
#   ./run.sh up      build and start one controller and three brokers
#   ./run.sh demo    the story in the terminal: batches, groups, a dead leader, a frozen leader, what acks=1 can lose
#   ./run.sh test    unit and in-process cluster tests (add "containers" for the tests with real processes)
#   ./run.sh smoke   the end-to-end journey on the running stack
#   ./run.sh load    about a minute of load; prints throughput and percentiles
#   ./run.sh down    stop everything and delete its data
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
dc() { docker compose -f "$here/deploy/compose/compose.yaml" "$@"; }
q() { dc exec -T tools queue "$@"; }
say() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }
leader() { q topics | awk -v p="$1" '$1 == p { print $3 }'; }
wait_for_leader() { # partition, broker that must not lead
  local l
  for _ in $(seq 1 60); do l=$(leader "$1"); [ "$l" != "$2" ] && [ "$l" != NONE ] && { echo "$l"; return; }; sleep 0.5; done
  echo "no new leader" >&2; return 1
}
wait_in_sync() { for _ in $(seq 1 60); do q topics | grep "^$1 " | grep -E 'in sync \[[0-9], [0-9], [0-9]\]' >/dev/null && return; sleep 1; done; echo "$1 is not fully in sync" >&2; return 1; }

demo() {
  dc ps --status running --services | grep broker-3 >/dev/null || { echo "start the stack with ./run.sh up"; exit 1; }
  local t="demo-$RANDOM" l n
  say "A topic is a set of logs"
  q create "$t" --partitions 3
  q topics | grep -E "^broker|^$t"
  note "Each partition has three copies on brokers in three zones. One copy leads, and producers and consumers talk only to it."

  say "The same key always goes to the same partition"
  printf 'anna\torder placed\nben\torder placed\nanna\torder paid\nanna\torder sent\nben\torder cancelled\n' | q produce "$t"
  q consume "$t" --group billing --max 5 --seconds 20
  note "The events of one customer stay in order. Between customers there is no order, and that is what lets partitions work in parallel."

  say "A log is not used up by reading"
  q consume "$t" --group fraud-check --max 5 --seconds 20 --quiet
  q group billing
  note "Another group reads the same five messages. The broker keeps one number per group and partition: the position."

  say "Two members share a group"
  dc exec -T tools queue consume "$t" --group workers --seconds 22 --quiet 2>&1 | sed 's/^/   first member:  /' &
  sleep 6
  dc exec -T tools queue consume "$t" --group workers --seconds 9 --quiet 2>&1 | sed 's/^/   joined later:  /' &
  sleep 5; q group workers
  wait
  note "Only the moved partition stopped for a moment. When the member that joined later left, its partition went back."

  say "The leader is killed while messages flow"
  q create "$t-kill" --partitions 1; l=$(leader "$t-kill-0"); note "broker $l leads; it gets SIGKILL in 4 seconds"
  dc exec -T tools queue trial "$t-kill" --seconds 14 | sed 's/^/   /' & sleep 4
  dc kill -s KILL "broker-$l" >/dev/null 2>&1; n=$(wait_for_leader "$t-kill-0" "$l"); note "broker $n leads now"
  wait; dc start "broker-$l" >/dev/null 2>&1; wait_in_sync "$t-kill-0"
  note "lost=0 repeated=0: the new leader had every confirmed message, and it recognised the batches that were sent again."

  say "The leader is frozen, replaced, and wakes up"
  l=$(leader "$t-kill-0"); note "broker $l is paused for 8 seconds"
  dc exec -T tools queue trial "$t-kill" --seconds 18 | sed 's/^/   /' & sleep 4
  dc pause "broker-$l" >/dev/null 2>&1; n=$(wait_for_leader "$t-kill-0" "$l"); note "broker $n leads now"; sleep 4
  dc unpause "broker-$l" >/dev/null 2>&1; wait; wait_in_sync "$t-kill-0"
  note "The old leader woke up with an old epoch. Nobody follows that epoch any more, so it could not confirm anything, and it cut its extra messages."

  say "The same accident with acks=1"
  l=$(leader "$t-kill-0"); note "broker $l is paused again, but now the producer trusts the leader alone"
  dc exec -T tools queue trial "$t-kill" --seconds 14 --acks 1 | sed 's/^/   /' & sleep 4
  dc pause "broker-$l" >/dev/null 2>&1; wait_for_leader "$t-kill-0" "$l" >/dev/null; sleep 2
  dc unpause "broker-$l" >/dev/null 2>&1; wait; wait_in_sync "$t-kill-0"
  note "Messages are lost here. The frozen leader woke up, still believed that it led, and confirmed alone what had been waiting. Then it learned the truth and cut its log."

  say "What is on the disk"
  l=$(leader "$t-kill-0"); curl -s "http://localhost:2051$l/api/v1/partitions/$t-kill/0/segments"; echo
  dc exec -T "broker-$l" ls -l "/data/$t-kill-0" | sed 's/^/   /'
}

case "${1:-help}" in
  up) dc up -d --build --wait; note "brokers on localhost:20501-20503, admin on http://localhost:20511/api/v1/cluster" ;;
  demo) demo ;;
  test) cd "$here/services/broker" && if [ "${2:-}" = containers ]; then ./gradlew test -PwithContainers; else ./gradlew test; fi ;;
  smoke) bash "$here/tests/e2e/smoke.sh" ;;
  load) bash "$here/tests/performance/load.sh" "${@:2}" ;;
  down) dc down -v --remove-orphans ;;
  *) sed -n '2,8p' "$0" | sed 's/^# //' ;;
esac
