# Shared by run.sh and smoke.sh: signed calls with curl, which can make S3 signatures by itself. Works with bash 3.2.
G1=${GATEWAY1:-http://localhost:21401}; G2=${GATEWAY2:-http://localhost:21402}
TMP=$(mktemp -d)
here="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
compose() { docker compose -f "$here/deploy/compose/compose.yaml" "$@"; }
fail() { echo "FAIL: $*" >&2; [ -f "$TMP/body" ] && head -c 600 "$TMP/body" >&2; echo >&2; exit 1; }
# s3 <user> <method> <url> [curl options]: body into $TMP/body, headers into $TMP/headers, status into $code
s3() {
  local user=$1 method=$2 url=$3; shift 3
  # Like every S3 client: a 503 means "again in a moment", and all these requests may be repeated.
  code=$(curl -s --retry 3 --retry-delay 2 -o "$TMP/body" -D "$TMP/headers" -w '%{http_code}' --aws-sigv4 "aws:amz:us-east-1:s3" --user "$user:$user-secret-only-for-local-use" -X "$method" "$@" "$url") || code=000
}
expect() { [ "$code" = "$1" ] || fail "$2: expected $1, got $code"; }
field() { grep -o "\"$1\":[^,}]*" "$TMP/body" | head -1 | cut -d: -f2- | tr -d '"'; }
sum() { shasum -a 256 "$1" 2>/dev/null | cut -d' ' -f1 || sha256sum "$1" | cut -d' ' -f1; }
wait_ready() {
  local p i
  for p in 21411 21412; do
    for i in $(seq 1 90); do curl -sf "http://localhost:$p/actuator/health/readiness" >/dev/null && break; [ "$i" = 90 ] && fail "gateway $p is not ready"; sleep 2; done
  done
  for i in $(seq 1 30); do s3 admin GET "$G1/_admin/nodes"; [ "$(up_nodes)" = 7 ] && return; sleep 1; done
  fail "not all seven nodes are up"
}
up_nodes() { grep -o '"status":"UP"' "$TMP/body" | wc -l | tr -d ' '; }
wait_status() { # node, status, seconds
  local i
  for i in $(seq 1 "$3"); do
    s3 admin GET "$G1/_admin/nodes"
    grep -o "\"id\":$1,[^}]*" "$TMP/body" | grep -q "\"status\":\"$2\"" && return; sleep 1
  done
  fail "node $1 did not become $2"
}
wait_repaired() { local i; for i in $(seq 1 "$1"); do s3 admin GET "$G1/_admin/repairs"; [ "$(field waiting)" = 0 ] && return; sleep 1; done; fail "repairs still waiting: $(field waiting)"; }
layout() { s3 admin GET "$G1/_admin/layout?bucket=$1&key=$2"; expect 200 "layout of $2"; }
# flips one byte of a shard inside the volume file of a node, as a dying disk would
damage() { # node, blob, stripe, shard
  local h vol off
  h=$(curl -s -I -H 'X-Node-Token: local-node-token-local-node-token' "http://localhost:2142$1/shards/$2/$3/$4" | tr -d '\r')
  vol=$(printf '%s\n' "$h" | awk 'tolower($1)=="x-volume:"{print $2}'); off=$(printf '%s\n' "$h" | awk 'tolower($1)=="x-offset:"{print $2}')
  [ -n "$off" ] || fail "node $1 does not hold the shard"
  compose exec -T "node-$1" sh -c "old=\$(od -An -tu1 -j $((off + 100)) -N 1 /data/$vol | tr -d ' '); printf \"\\\\\$(printf '%03o' \$((old ^ 1)))\" | dd of=/data/$vol bs=1 seek=$((off + 100)) conv=notrunc 2>/dev/null"
  echo "   node $1, $vol, byte $((off + 100)): one bit flipped"
}
trap 'rm -rf "$TMP"' EXIT
