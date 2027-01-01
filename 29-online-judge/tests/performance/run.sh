#!/usr/bin/env bash
# All measurements of results.md, on a running stack (./run.sh up). Takes about five minutes.
set -euo pipefail
cd "$(dirname "$0")/../.."
c() { docker compose -f deploy/compose/compose.yaml "$@"; }
load() { c --profile load run --rm --no-deps -T loader "$@" 2>&1 | grep -v "^Picked up"; }
finish() { for i in 1 2 3 4 5 6 7 8; do docker rm -f "online-judge-noise-$i" >/dev/null 2>&1 || true; done; }
trap finish EXIT
if [ "${1:-}" != noise ]; then          # "run.sh noise" repeats only the last part
echo "== Judge-service and PostgreSQL alone (pretended runners)"
c stop agent-1 agent-2 >/dev/null 2>&1
load intake
c start agent-1 agent-2 >/dev/null 2>&1; sleep 4
echo "== The whole system with two real runners"
load verdicts &
running=$!; sleep 45; docker stats --no-stream --format '   {{.Name}} {{.CPUPerc}} {{.MemUsage}}' | grep online-judge || true; wait $running
fi
echo "== The same program on a quiet machine"
load noise
echo "== The same program beside eight busy loops"
# One container for each loop: the kernel shares the processor out between containers, so eight loops in one of them would count as one neighbour.
for i in 1 2 3 4 5 6 7 8; do docker run -d --rm --name "online-judge-noise-$i" --network none --memory 16m --pids-limit 5 busybox:1.37.0 timeout 120 sh -c 'while :; do :; done' >/dev/null; done
load noise
