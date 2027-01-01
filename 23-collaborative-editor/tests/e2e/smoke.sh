#!/usr/bin/env bash
# The journey on the compose stack: concurrent typing through two servers, offline merge, undo, resent updates, no access, Redis stopped, a server killed.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
for n in "${EDITOR1:-http://localhost:21310}" "${EDITOR2:-http://localhost:21311}"; do
  ok=
  for _ in $(seq 1 90); do curl -sf "$n/actuator/health/readiness" > /dev/null && { ok=1; break; }; sleep 2; done
  [ -n "$ok" ] || { echo "FAIL: $n is not ready" >&2; exit 1; }
done
node "$here/journey.mjs" "$@"
echo "SMOKE OK"
