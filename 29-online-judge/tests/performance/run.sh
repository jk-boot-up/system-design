#!/usr/bin/env bash
# All measurements of results.md, on a running stack (./run.sh up). Takes about three minutes.
set -euo pipefail
cd "$(dirname "$0")/../.."
c() { docker compose -f deploy/compose/compose.yaml "$@"; }
finish() { docker rm -f online-judge-noise >/dev/null 2>&1 || true; }
trap finish EXIT
echo "== Judge-service and PostgreSQL alone (pretended runners)"
c stop agent-1 agent-2 >/dev/null 2>&1
java tests/performance/Load.java intake
c start agent-1 agent-2 >/dev/null 2>&1; sleep 4
echo "== The whole system with two real runners"
java tests/performance/Load.java verdicts &
load=$!; sleep 30; docker stats --no-stream --format '   {{.Name}} {{.CPUPerc}} {{.MemUsage}}' | grep online-judge || true; wait $load
echo "== The same program on a quiet machine"
java tests/performance/Load.java noise
echo "== The same program beside eight busy loops"
docker run -d --rm --name online-judge-noise --network none --memory 32m --pids-limit 20 busybox:1.37.0 timeout 120 sh -c 'for i in 1 2 3 4 5 6 7; do (while :; do :; done) & done; while :; do :; done' >/dev/null
java tests/performance/Load.java noise
