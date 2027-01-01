# Shared by the smoke test and the demo. Needs curl and python3. Works with bash 3.2.
GW=${GATEWAY:-http://127.0.0.1:21501}
A=${ENGINE_A:-http://127.0.0.1:21521}; B=${ENGINE_B:-http://127.0.0.1:21522}
here="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
dc() { docker compose -f "$here/deploy/compose/compose.yaml" "$@"; }
body=$(mktemp); trap 'rm -f "$body"' EXIT
fail() { echo "FAIL: $*" >&2; echo "last answer: $(cat "$body")" >&2; exit 1; }
# field of the last answer, as a Python expression on d
j() { python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(eval(sys.argv[2]))' "$body" "$1"; }
call() { # token method path [json] -> prints the status code, keeps the body
  curl -s -o "$body" -w '%{http_code}' -X "$2" "$GW/api/v1$3" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' ${4:+-d "$4"}
}
want() { local w=$1 c; shift; c=$(call "$@"); [ "$c" = "$w" ] || fail "$2 $3 ${4:-}: expected $w, got $c"; }
token() { curl -sf -X POST "$GW/api/v1/dev/token" -H 'Content-Type: application/json' -d "{\"account\":$1,\"operator\":$2}" | sed 's/.*"token":"\([^"]*\)".*/\1/'; }
order() { # client side type price quantity [symbol]
  local p=",\"price\":\"$4\""; [ "$4" = - ] && p=
  echo "{\"clientOrderId\":$1,\"symbol\":\"${6:-QFTHR}\",\"side\":\"$2\",\"type\":\"$3\"$p,\"quantity\":$5}"
}
state() { curl -s -m 2 "$1/state" | python3 -c 'import json,sys; print(json.load(sys.stdin)[sys.argv[1]])' "$2" 2>/dev/null || echo down; }
now() { python3 -c 'import time; print(int(time.time()*1000))'; }
wait_for() { # text, command...
  local what=$1; shift
  for _ in $(seq 1 300); do "$@" && return 0; sleep 0.2; done
  fail "waited a minute for: $what"
}
in_sync() { [ "$(state $A standbyInSync)" = True ] || [ "$(state $B standbyInSync)" = True ]; }
same_place() { [ "$(state $A last)" = "$(state $B last)" ]; }
history_is_complete() { # the history may be minutes late after a load test
  local seen want; seen=$(curl -s "$GW/actuator/prometheus" | awk '/^exchange_projector_next_event/ {printf "%d", $2}')
  find_primary; want=$(state $PU events); [ "$want" != down ] && [ "${seen:-0}" -gt "$want" ]
}
find_primary() { if [ "$(state $A role)" = PRIMARY ]; then P=engine-a; PU=$A; S=engine-b; SU=$B; else P=engine-b; PU=$B; S=engine-a; SU=$A; fi; }
# Two fresh accounts for each run, and client order ids that no earlier run used.
R=$(( $(date +%s) % 9000 + 1 )); ADA=$(( R % 4000 + 100 )); BEN=$(( ADA + 4000 )); N=$(( $(date +%s) % 100000000 * 10 ))
tidy() { # token: cancels what the member still has open
  call "$1" GET "/orders?open=true&limit=200" >/dev/null
  for id in $(j '" ".join(str(o["orderId"]) for o in d)'); do call "$1" DELETE /orders/$id >/dev/null; done
}
