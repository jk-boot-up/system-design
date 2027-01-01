#!/usr/bin/env bash
# Two workers add 50 and 30 to a stock of 100 under a lock. The first is frozen between its read and its write until its lease is over.
#   paused-worker.sh no     the store trusts the lock alone
#   paused-worker.sh yes    the store compares fencing tokens
set -euo pipefail
. "$(dirname "$0")/lib.sh"
fenced=${1:?yes or no}
SLOW=distributed-lock-service-slow-worker
cleanup() { docker unpause $SLOW >/dev/null 2>&1 || true; docker rm -f $SLOW >/dev/null 2>&1 || true; rm -f "$BODY"; }
trap cleanup EXIT
docker rm -f $SLOW >/dev/null 2>&1 || true
dc run --rm client stock --set 100 >/dev/null 2>&1
dc run -d --name $SLOW client worker --name slow --add 50 --think 3000 --fenced "$fenced" >/dev/null 2>&1
for _ in $(seq 1 200); do docker logs $SLOW 2>/dev/null | grep -q 'checks its lease' && break; sleep 0.1; done
docker pause $SLOW >/dev/null; echo "              (the slow worker is frozen; its lease of 3 seconds runs out)"
dc run --rm client worker --name quick --add 30 --fenced "$fenced" 2>/dev/null
docker unpause $SLOW >/dev/null; echo "              (the slow worker wakes up)"
docker wait $SLOW >/dev/null
docker logs $SLOW 2>/dev/null
echo "The stock is $(dc run --rm client stock 2>/dev/null | tr -d '\r'); it should be 180."
