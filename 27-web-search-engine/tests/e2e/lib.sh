# Shared by smoke.sh and demo.sh. JSON is read with python3, which macOS and Linux have.
R=${ROOT_URL:-http://localhost:21700}
ADMIN='Authorization: Bearer local-development-admin-token'
INNER='X-Internal-Token: local-development-internal-token'
JSON='Content-Type: application/json'
compose() { docker compose -f "$HERE/../../deploy/compose/compose.yaml" "$@"; }
search() { curl -s -G "$R/v1/search" --data-urlencode "q=$1" --data-urlencode "cache=${2:-false}" --data-urlencode "size=${3:-10}"; }
# field '<python expression over a>' reads JSON from the input
field() { python3 -c "import json,sys; a=json.load(sys.stdin); print($1)"; }
put() { python3 -c 'import json,sys; print(json.dumps(dict(url=sys.argv[1],title=sys.argv[2],body=sys.argv[3],links=[],crawledAt=int(sys.argv[4]))))' "$@" | curl -s -X PUT "$R/v1/pages" -H "$ADMIN" -H "$JSON" --data-binary @-; }
fault() { curl -s -o /dev/null -X POST "http://localhost:$1/internal/fault" -H "$INNER" -H "$JSON" -d "{\"delayMs\":$2,\"probability\":$3}"; }
now_ms() { python3 -c 'import time; print(int(time.time()*1000))'; }
