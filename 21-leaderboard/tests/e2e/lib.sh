# Shared by the smoke test and the demo. Works with the bash 3.2 of macOS.
N1=${NODE1:-http://localhost:21181}; N2=${NODE2:-http://localhost:21182}
COMPOSE="docker compose -f $(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)/deploy/compose/compose.yaml"
BODY=$(mktemp); trap 'rm -f "$BODY"' EXIT
fail() { echo "FAIL: $*" >&2; echo "last answer: $(cat "$BODY")" >&2; exit 1; }
# call <method> <url> [token] [json]: prints the status, keeps the body in $BODY
call() { curl -s -m 10 -o "$BODY" -w '%{http_code}' -X "$1" "$2" -H 'Content-Type: application/json' ${3:+-H "Authorization: Bearer $3"} ${4:+-d "$4"}; }
field() { sed -n "s/.*\"$1\":\"\{0,1\}\([^\",}]*\).*/\1/p" "$BODY"; }
token() { local c; c=$(call POST "$N1/api/v1/dev/token" "" "{\"player\":\"$1\"}"); [ "$c" = 200 ] || fail "sign-in of $1: $c"; field token; }
# The JSON is built here and passed on as a variable: bash 3.2 tears text with braces and commas apart when it stands inside "$( )".
score_json() { printf '{"runToken":"%s","score":%s}' "$1" "$2"; }
# play <node> <player> <score>: a whole game; prints the status of the score.
play() {
  local t r c j; t=$(token "$2")
  c=$(call POST "$1/api/v1/runs" "$t"); [ "$c" = 201 ] || { echo "$c"; return; }
  r=$(field token); j=$(score_json "$r" "$3")
  call POST "$1/api/v1/scores" "$t" "$j"
}
wait_for() { # <seconds> <text> <url>: until the answer contains the text
  local i=0
  while [ $i -lt "$1" ]; do call GET "$3" >/dev/null || true; grep -q "$2" "$BODY" && return 0; sleep 1; i=$((i + 1)); done
  return 1
}
