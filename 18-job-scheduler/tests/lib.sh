# Shared by run.sh, the smoke test and the load test. Works with bash 3.2.
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE="docker compose -f $ROOT/deploy/compose/compose.yaml"
API1=http://127.0.0.1:20881 API2=http://127.0.0.1:20882 TARGET=http://127.0.0.1:20895
CLIENT=local-client-token-demo

api() { # method path [body] [idempotency key]; asks the other node when one does not answer
  local m=$1 p=$2 b=${3:-} k=${4:-} base
  for base in $API1 $API2 $API1 $API2; do
    curl -sS -m 10 -X "$m" "$base$p" -H "Authorization: Bearer $CLIENT" -H 'Content-Type: application/json' ${k:+-H "Idempotency-Key: $k"} ${b:+-d "$b"} 2>/dev/null && return 0
    sleep 1
  done
  return 1
}
json() { python3 -c 'import json,sys
d=json.load(sys.stdin)
for k in sys.argv[1].split("."): d=d[int(k)] if isinstance(d,list) else d[k]
print(d)' "$1"; }
sql() { $COMPOSE exec -T postgres psql -U scheduler -qAt -F ' | ' -c "$1"; }
until_true() { # seconds, then a command
  local end=$(( $(date +%s) + $1 )); shift
  until "$@" >/dev/null 2>&1; do [ "$(date +%s)" -ge "$end" ] && return 1; sleep 0.5; done
}
in_seconds() { python3 -c 'import datetime,sys
print((datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(seconds=float(sys.argv[1]))).isoformat().replace("+00:00","Z"))' "$1"; }
run_state() { api GET "/v1/runs/$1" | json run.state; }
run_is() { [ "$(run_state "$1")" = "$2" ]; }
owns() { [ "$(sql "SELECT count(*) FROM shard_lease WHERE owner LIKE '$1-%' AND lease_until > now()")" = "$2" ]; }
owner_of_task() { sql "SELECT worker_id FROM task_run WHERE run_id = '$1' AND state = 'RUNNING'"; }
has_worker() { [ -n "$(owner_of_task "$1")" ]; }
