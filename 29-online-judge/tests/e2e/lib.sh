# Helpers for the scripts in this folder. Needs curl and python3 (for reading JSON).
API=${JUDGE:-http://localhost:21980}
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
fail() { echo "FAIL: $*" >&2; exit 1; }
field() { python3 -c 'import json,sys
v=json.load(sys.stdin)
for k in sys.argv[1].split("."): v=v[int(k)] if isinstance(v,list) else v.get(k)
print("" if v is None else v)' "$1"; }
token() { curl -sf -X POST "$API/api/v1/dev/token" -H 'Content-Type: application/json' -d "{\"userId\":\"$1\"}" | field token; }
get() { curl -s "$API$2" -H "Authorization: Bearer $1"; }
send() { local t=$1 m=$2 p=$3 b=${4:-}; curl -s -X "$m" "$API$p" -H "Authorization: Bearer $t" -H 'Content-Type: application/json' ${b:+-d "$b"}; }
# submit <token> <problem> <JAVA|PYTHON> <file> [contest] prints the id
submit() {
  python3 -c 'import json,sys
d={"problem":sys.argv[1],"language":sys.argv[2],"source":open(sys.argv[3]).read()}
if len(sys.argv)>4 and sys.argv[4]: d["contestId"]=int(sys.argv[4])
print(json.dumps(d))' "$2" "$3" "$4" "${5:-}" |
  curl -s -X POST "$API/api/v1/submissions" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' -H "Idempotency-Key: ${KEY:-$RANDOM$RANDOM$RANDOM}" -d @- | field id
}
verdict() { # <token> <id> waits and prints the whole answer
  local r i
  for i in 1 2 3 4 5 6; do r=$(get "$1" "/api/v1/submissions/$2?wait=20"); [ -n "$(field verdict <<<"$r")" ] && break; done
  echo "$r"
}
line() { python3 -c 'import json,sys
r=json.load(sys.stdin)
print("  %-14s %s tests passed, slowest %s ms of processor, %s MB%s" % (r["verdict"], str(r["testsPassed"])+"/"+str(r["tests"]), r["cpuMillis"], round((r["memoryKb"] or 0)/1024), ", failed at test %s" % r["failedTest"] if r["failedTest"] else ""))
if r["message"]: print("  " + r["message"].split("\n")[0])'; }
expect() { local got; got=$(field verdict <<<"$2"); [ "$got" = "$1" ] || fail "expected $1, got $got: $2"; }
ready() { local i; for i in $(seq 1 90); do curl -sf "$API/actuator/health/readiness" >/dev/null && curl -sf http://localhost:21981/health >/dev/null && curl -sf http://localhost:21982/health >/dev/null && return; sleep 1; done; fail "the stack is not ready; start it with ./run.sh up"; }
