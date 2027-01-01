#!/usr/bin/env bash
# The one command for this system.
#   ./run.sh up      build and start everything (at most 1.9 GB of memory)
#   ./run.sh demo    tell the story in the terminal, on the running stack
#   ./run.sh test    unit tests, tests on real stores, and the smoke test on the running stack
#   ./run.sh load    one minute of load, then a check that no click was lost or counted twice
#   ./run.sh down    stop everything and delete its data
set -euo pipefail
. "$(cd "$(dirname "$0")" && pwd)/tests/e2e/lib.sh"
need() { for t in "$@"; do command -v "$t" > /dev/null || { echo "$t is missing; see PREREQUISITES.md" >&2; exit 1; }; done; }
title() { printf '\n\033[1m== %s\033[0m\n' "$1"; }
note() { printf '   %s\n' "$1"; }
show_ad() { sql "SELECT '   ' || rpad(reason, 18) || n FROM (SELECT 'BILLED' AS reason, coalesce(sum(clicks), 0) AS n FROM ad_minute WHERE ad_id = '$1'
                 UNION ALL SELECT reason, sum(clicks) FROM ad_rejected_minute WHERE ad_id = '$1' GROUP BY reason) t"; }

up() {
  need docker curl jq
  compose up -d --build
  echo "waiting until all partitions are read"; wait_for 240 "all services ready" ready
  echo "ready: collector $collector, reports $report"
}

demo() {
  need docker curl jq
  wait_for 10 "the stack; start it with ./run.sh up" ready
  local id=$(date +%s) minute
  title "One impression, one bill"
  note "A person clicks an ad, the page is slow, and they click again. The link carries the id of the impression."
  local ad=acme.shoes-$id token; token=$(impressions "$ad" 1 3000 | jq -r '.[0]')
  note "GET /c/${token:0:24}…  -> $(code -A Mozilla "$collector/c/$token"), and again -> $(code -A Mozilla "$collector/c/$token")"
  wait_for 30 "the click" equals 1 billed "$ad"; wait_for 30 "the copy" equals 1 refused "$ad" DUPLICATE; show_ad "$ad"

  title "Clicks that are not from a customer"
  note "Forty people, a crawler, and one device that clicks ten times in a minute."
  impressions "$ad" 40 3000 | group "p$id" 0 | send > /dev/null
  impressions "$ad" 5 3000 | group "b$id" 0 "ExampleBot/1.0" | send > /dev/null
  impressions "$ad" 10 3000 | group "x" 0 | jq -c --arg d "clicker$id" '.clicks |= map(.deviceId = $d)' | send > /dev/null
  wait_for 30 "the counts" equals 44 billed "$ad"; show_ad "$ad"
  note "The device is billed three times; after that the clicks are counted, but nobody pays for them."

  title "A worker is killed in the middle of the traffic"
  local crash=acme.crash-$id i
  for i in 1 2 3 4 5 6; do
    impressions "$crash" 300 3000 | group "c$id-$i" 0 | send > /dev/null
    [ "$i" = 3 ] && { compose kill -s KILL aggregator-1 > /dev/null 2>&1; note "1,800 clicks are being sent; aggregator-1 was killed after 900"; }
  done
  wait_for 60 "1,800 clicks" equals 1800 billed "$crash"
  sql "SELECT '   partition ' || source_partition || ': owner ' || owner || ', epoch ' || epoch FROM partition_progress ORDER BY 1"
  compose up -d --no-build aggregator-1 > /dev/null 2>&1
  note "billed: $(billed "$crash"). Counts and log position are one transaction, so the new owner continues exactly there."

  title "A phone was offline, and a replay corrects the bill"
  local hats=acme.hats-$id; minute=$(($(now_ms) / 60000 * 60000 + 60000))
  impressions "$hats" 20 3000 | group "h$id" 0 | send > /dev/null
  impressions "$hats" 3 490000 | group "o$id" 480000 | send > /dev/null
  wait_for 60 "late clicks" equals 3 late "$hats"; note "live count: $(billed "$hats") billed, $(late "$hats") late"
  note "Three clicks happened eight minutes ago. Their minute was closed, so they are kept but not billed."
  note "Waiting until the present minute is closed (up to 80 s) …"; wait_for 150 "a closed minute" final_after "$minute"
  replay --last-minutes 15 --reason "demo"
  show_ad "$hats"

  title "Every record has exactly one verdict"
  note "records in the raw log: $(in_log)     verdicts in the books: $(judged)"
}

tests() {
  need docker java
  for s in click-aggregator click-collector report-api; do (cd "$root/services/$s" && ./gradlew test -PwithContainers); done
  if ready > /dev/null 2>&1; then bash "$root/tests/e2e/smoke.sh"; else echo "the smoke test needs ./run.sh up"; fi
}

load() {
  need docker curl jq
  wait_for 10 "the stack; start it with ./run.sh up" ready
  compose --profile load run --rm -T loader /load/LoadTest.java "$@" 2>&1 | grep -v "^Picked up"
  echo "records in the raw log: $(in_log), verdicts in the books: $(judged)"
}

case ${1:-} in
  up) up ;; demo) demo ;; test) tests ;; load) shift; load "$@" ;;
  down) compose --profile load down -v --remove-orphans ;;
  *) sed -n '2,7p' "$0" | cut -c3-; exit 64 ;;
esac
