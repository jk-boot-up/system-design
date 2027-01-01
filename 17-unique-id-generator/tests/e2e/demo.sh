#!/usr/bin/env bash
# Tells the story of the design on the running stack. Every value on the screen comes from the nodes.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
trap 'lab_clock $A 0; lab_clock $B 0; dc unpause postgres > /dev/null 2>&1 || true' EXIT
head() { printf '\n\033[1m== %s\033[0m\n%s\n\n' "$1" "$2"; }
show() { python3 -c '
import json, sys
for line in sys.stdin:
    i = int(line); ms = i >> 22
    print("  %d   time +%d ms   worker %d   sequence %d" % (i, ms, i >> 12 & 1023, i & 4095))'; }
table() { dc exec -T postgres psql -U ids -d ids -c "$1" | sed 's/^/  /'; }

head "What is inside an identifier" "41 bits of time, 10 bits of worker, 12 bits of sequence. The time counts from the first of January 2026."
new $A snowflake 3 | ids | show; new $B snowflake 2 | ids | show

head "Reserved time, not only a reserved number" "Each node wrote the end of its window into the database before it used it. Nobody gets the same number before that moment."
table "SELECT worker_id, epoch, owner, to_timestamp(reserved_until / 1000.0)::time(0) AS reserved_until, now()::time(0) FROM worker_lease WHERE owner IS NOT NULL ORDER BY 1"

head "Five thousand identifiers in one call" "A millisecond holds 4096. The rest carries into the next millisecond, as in an ordinary addition."
new $A snowflake 5000 | ids | sed -n '1p;4000p;4096p;5000p' | show

head "The clock goes back by 40 milliseconds" "The generator goes on counting after its last identifier. Order is kept, and nobody notices."
new $A snowflake | ids | show; lab_clock $A -40; new $A snowflake 2 | ids | show

head "The clock goes back by five seconds" "That is more than the drift budget of 50 milliseconds. The node refuses, and says for how long. The other node answers."
lab_clock $A -5000; new $A snowflake | python3 -m json.tool | sed 's/^/  /'; new $B snowflake | ids | show; lab_clock $A 0

head "Small numbers from ranges" "Each node fetched a thousand numbers. They are short, but their order between nodes is not the order of time."
s="demo-$(date +%s)"
curl -s -X PUT -H "X-Operator-Key: $KEY" -H 'Content-Type: application/json' -d '{"startAt":1}' "$A/v1/series/$s" > /dev/null
for n in $A $B $A; do printf '  %s: %s\n' "$n" "$(curl -s -X POST "$n/v1/series/$s/numbers?count=3" | ids | tr '\n' ' ')"; done

head "A code that gives nothing away" "Three identifiers side by side, and the codes that customers see. The code is a keyed permutation, so it needs no table."
new $A snowflake 3 | ids | while read -r i; do printf '  %s -> %s\n' "$i" "$(curl -s "$A/v1/ids/$i/public-code" | field code)"; done

head "The database freezes" "The nodes live on their reserved window of 20 seconds, then they stop rather than risk a duplicate. UUID version 7 does not care."
dc pause postgres > /dev/null 2>&1
i=0; while [ $i -lt 13 ]; do printf '  after %2d s: snowflake %s   uuid7 %s\n' $((i * 2)) "$(code -X POST $A/v1/ids/snowflake)" "$(code -X POST $A/v1/ids/uuid7)"; sleep 2; i=$((i + 1)); done
dc unpause postgres > /dev/null 2>&1; wait_code 200 40 -X POST $A/v1/ids/snowflake; echo "  database back: snowflake 200"
echo; echo "Now run ./run.sh load for the numbers, and open design/walkthrough/index.html for the animation."
