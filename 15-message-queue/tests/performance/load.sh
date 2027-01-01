#!/usr/bin/env bash
# Load test on the running compose stack. The generator runs in the "tools" container, so it shares the CPU with the brokers.
#   load.sh          a fixed rate (latency) and full speed (throughput) with every acks setting: about two and a half minutes
#   load.sh batches  the effect of batching and compression
set -euo pipefail
here="$(cd "$(dirname "$0")/../.." && pwd)"
dc() { docker compose -f "$here/deploy/compose/compose.yaml" "$@"; }
q() { dc exec -T tools queue "$@"; }
S=${SECONDS_EACH:-10}; T="load-$RANDOM$RANDOM"
q create "$T" --partitions 6 --retention-bytes 200000000 >/dev/null
case "${1:-acks}" in
  acks)
    for acks in -1 1; do q perf "$T" --rate "${RATE:-20000}" --warmup "${WARMUP:-10}" --seconds "$S" --acks $acks; done
    for acks in -1 1 0; do q perf "$T" --warmup "${WARMUP:-10}" --seconds "$S" --acks $acks --no-consumer; done ;;
  batches)
    q perf "$T" --warmup "${WARMUP:-10}" --seconds "$S" --batch 1 --linger 0 --no-consumer
    for b in 4096 16384 65536 262144; do q perf "$T" --warmup "${WARMUP:-10}" --seconds "$S" --batch $b --linger 2 --no-consumer; done
    q perf "$T" --warmup "${WARMUP:-10}" --seconds "$S" --compress --no-consumer ;;
esac
