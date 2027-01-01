# Small tools for the demo and the smoke test. Works with the bash 3.2 of macOS.
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
collector=http://127.0.0.1:21080 report=http://127.0.0.1:21081
partner_key=local-partner-key-1 acme_key=local-acme-key-0001 operator_key=local-operator-key-1

curl() { command curl --max-time 30 "$@"; }
compose() { docker compose -f "$root/deploy/compose/compose.yaml" "$@"; }
sql() { compose exec -T postgres psql -U clicks -d clicks -Atc "$1"; }
now_ms() { echo $(($(date +%s) * 1000)); }
iso() { jq -rn --argjson ms "$1" '$ms / 1000 | floor | todate'; }
code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }

wait_for() { # seconds, what, command…
  local until=$(($(date +%s) + $1)) what=$2; shift 2
  while ! "$@" > /dev/null 2>&1; do
    [ "$(date +%s)" -lt "$until" ] || { echo "waited in vain: $what" >&2; return 1; }
    sleep 1
  done
}
ready() { curl -sf "$collector/actuator/health/readiness" && curl -sf "$report/actuator/health/readiness" && [ "$(sql 'SELECT count(watermark_ms) FROM partition_progress')" = 8 ]; }

impressions() { # ad, how many, shown how many ms ago → a JSON array of tokens
  curl -sf "$collector/v1/dev/impressions" -H 'Content-Type: application/json' -d "{\"adId\":\"$1\",\"priceMicros\":250000,\"count\":$2,\"shownMsAgo\":$3}"
}
group() { # tokens on stdin, prefix of the device names, clicked how many ms ago, agent → the body for POST /v1/clicks
  jq -c --arg p "$1" --argjson at "$(($(now_ms) - $2))" --arg ua "${3:-ShopApp/2.0}" \
    '{clicks: [to_entries[] | {token: .value, clickedAt: $at, deviceId: "\($p)-\(.key)", ip: "\($p)-address-\(.key)", userAgent: $ua}]}'
}
send() { curl -sf "$collector/v1/clicks" -H 'Content-Type: application/json' -H "X-Api-Key: $partner_key" -d @-; }

billed() { sql "SELECT coalesce(sum(clicks), 0) FROM ad_minute WHERE ad_id = '$1'"; }
refused() { sql "SELECT coalesce(sum(clicks), 0) FROM ad_rejected_minute WHERE ad_id = '$1' AND reason = '$2'"; }
# The live table, not the view: when a replay is in force for a minute, the view shows its rows, and a click that came after it waits for the next one.
late() { sql "SELECT coalesce(sum(clicks), 0) FROM click_rejected_minute WHERE ad_id = '$1' AND reason = 'LATE'"; }
judged() { sql "SELECT (SELECT coalesce(sum(clicks), 0) FROM click_minute) + (SELECT coalesce(sum(clicks), 0) FROM click_rejected_minute) + (SELECT count(*) FROM poison_record)"; }
in_log() { compose exec -T -e KAFKA_HEAP_OPTS=-Xmx64m kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server localhost:9092 --topic clicks.raw | awk -F: '{n += $3} END {print n + 0}'; }
equals() { local want=$1; shift; [ "$("$@")" = "$want" ]; }
final_after() { [ "$(sql 'SELECT min(watermark_ms) FROM partition_progress')" -ge "$1" ]; }
replay() { compose run --rm --no-deps -T aggregator-1 replay "$@"; }
