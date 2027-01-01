#!/usr/bin/env bash
# A journey over the running compose stack; ends with an error at the first thing that is not as it should be. Takes about three minutes.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
ok() { echo "  ok  $1"; }
fail() { echo "FAIL  $1" >&2; exit 1; }
expect() { # what, wanted, found
  [ "$2" = "$3" ] || fail "$1: wanted $2, found $3"; ok "$1: $3"; }
run=$(date +%s)
shoes=acme.shoes-$run hats=acme.hats-$run crash=acme.crash-$run outage=acme.outage-$run

echo "start"
wait_for 180 "all services ready" ready; ok "collector and report are ready, all 8 partitions are being read"

echo "a click on a web page"
token=$(impressions "$shoes" 1 3000 | jq -r '.[0]')
expect "redirect" 302 "$(code -A 'Mozilla/5.0' "$collector/c/$token")"
expect "the same link again" 302 "$(code -A 'Mozilla/5.0' "$collector/c/$token")"
expect "a forged link" 400 "$(code "$collector/c/${token}x.y")"

echo "clicks from an app, and a crawler"
impressions "$shoes" 40 3000 | group "app$run" 0 | send > /dev/null
impressions "$shoes" 5 3000 | group "bot$run" 0 "ExampleBot/1.0" | send > /dev/null
wait_for 30 "41 billed clicks" equals 41 billed "$shoes"; ok "billed: 41"
expect "duplicates" 1 "$(refused "$shoes" DUPLICATE)"
expect "crawler clicks" 5 "$(refused "$shoes" BOT_AGENT)"
minute=$(($(now_ms) / 60000 * 60000))
expect "no bill for an open minute" 409 "$(code -H "X-Api-Key: $acme_key" "$report/v1/ads/$shoes/bill?from=$(iso $((minute - 300000)))&to=$(iso $((minute + 60000)))")"
expect "another advertiser finds nothing" 404 "$(code -H "X-Api-Key: local-globex-key-1" "$report/v1/ads/$shoes/clicks?from=$(iso $((minute - 300000)))&to=$(iso $((minute + 60000)))")"

echo "an aggregator is killed while clicks arrive"
for i in 1 2 3 4 5 6; do
  impressions "$crash" 300 3000 | group "crash$run-$i" 0 | send > /dev/null
  [ "$i" = 3 ] && compose kill -s KILL aggregator-1 > /dev/null 2>&1
done
wait_for 60 "1800 billed clicks" equals 1800 billed "$crash"
compose up -d --no-build aggregator-1 > /dev/null 2>&1
sleep 5; expect "billed after the crash" 1800 "$(billed "$crash")"

echo "Kafka hangs"
impressions "$outage" 10 3000 | jq -r '.[]' > /tmp/adclicks-$run
docker pause ad-click-aggregation-kafka-1 > /dev/null
trap 'docker unpause ad-click-aggregation-kafka-1 > /dev/null 2>&1 || true; rm -f /tmp/adclicks-'$run EXIT
n=0; while read -r t; do n=$((n + 1)); expect_code=$(code -A "Phone/$n" "$collector/c/$t"); [ "$expect_code" = 302 ] || fail "redirect during the outage: $expect_code"; done < /tmp/adclicks-$run
ok "10 people were sent on while Kafka did not answer"; sleep 6
docker unpause ad-click-aggregation-kafka-1 > /dev/null
in_books() { [ "$(($(billed "$outage") + $(refused "$outage" LATE)))" = 10 ]; }
wait_for 90 "the 10 clicks of the outage" in_books; ok "all 10 clicks are in the books: $(billed "$outage") billed, $(refused "$outage" LATE) late"

echo "a phone was offline, and a replay corrects the bill"
impressions "$hats" 20 3000 | group "hats$run" 0 | send > /dev/null
impressions "$hats" 3 490000 | group "offline$run" 480000 | send > /dev/null
wait_for 60 "3 late clicks" equals 3 refused "$hats" LATE; ok "3 clicks came 8 minutes late: kept, not billed"
last=$(($(now_ms) / 60000 * 60000 + 60000))
wait_for 150 "the last minute is final" final_after $last
replay --last-minutes 15 --reason "smoke test" || fail "the replay did not publish"
expect "billed with the late clicks" 23 "$(billed "$hats")"
expect "the live count is still kept" 20 "$(sql "SELECT sum(clicks) FROM click_minute WHERE ad_id = '$hats'")"
expect "the bill of a final range" 23 "$(curl -sf -H "X-Api-Key: $acme_key" "$report/v1/ads/$hats/bill?from=$(iso $((last - 900000)))&to=$(iso $last)" | jq .clicks)"

echo "every record has one verdict"
expect "records in the log and verdicts in the books" "$(in_log)" "$(judged)"
echo "smoke test passed"
