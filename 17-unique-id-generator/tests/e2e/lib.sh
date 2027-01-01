# Shared by the smoke test and the demonstration. Works with the bash 3.2 of macOS.
A=http://127.0.0.1:20781
B=http://127.0.0.1:20782
KEY=local-operator-key
here="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
dc() { docker compose -f "$here/deploy/compose/compose.yaml" "$@"; }
new() { curl -s -m 10 -X POST "$1/v1/ids/$2?count=${3:-1}"; }                     # node, kind, count
ids() { python3 -c 'import json,sys; print("\n".join(json.load(sys.stdin)["ids"]))'; }
field() { python3 -c 'import json,sys; v=json.load(sys.stdin).get(sys.argv[1]); print("" if v is None else v)' "$1"; }
code() { curl -s -m 10 -o /dev/null -w '%{http_code}' "$@"; }
lab_clock() { curl -s -m 10 -X POST "$1/v1/lab/clock?offsetMs=$2" > /dev/null; }  # node, milliseconds
wait_code() { # wanted code, seconds, curl arguments...
  local want=$1 left=$(($2 * 2)) got=; shift 2
  while [ "$left" -gt 0 ]; do got=$(code "$@" || true); [ "$got" = "$want" ] && return 0; sleep 0.5; left=$((left - 1)); done
  echo "still $got instead of $want: $*" >&2; return 1
}
