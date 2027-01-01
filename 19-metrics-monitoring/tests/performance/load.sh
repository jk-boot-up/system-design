#!/usr/bin/env bash
# One minute of pushes and graphs against one metrics server that is started for this test alone: production block length, fresh volume.
# The load generator runs in a container of the same network, so the port forwarding of Docker Desktop is not part of the numbers.
#   tests/performance/load.sh [seconds] [machines] [series per machine] [pushers] [viewers]
set -euo pipefail
cd "$(dirname "$0")/../.."
N=metrics-monitoring-load
clean() { docker rm -f $N >/dev/null 2>&1 || true; docker network rm $N >/dev/null 2>&1 || true; }
trap clean EXIT; clean
docker network create $N >/dev/null
printf 'store: {block: 2h, downsample: [{resolution: 5m, retention: 90d}]}\n' > "${TMPDIR:-/tmp}/$N.yaml"
docker run -d --name $N --network $N --memory 384m --cpus 2 -e CONFIG=/c.yaml -v "${TMPDIR:-/tmp}/$N.yaml:/c.yaml:ro" metrics-monitoring/metrics-server:0.1.0 >/dev/null
for _ in $(seq 1 60); do docker logs $N 2>&1 | grep -q '"started"' && break; sleep 1; done
docker run --rm --network $N --memory 384m --cpus 2 --entrypoint java metrics-monitoring/demo-shop:0.1.0 -cp 'lib/*' com.jkbootup.metrics.shop.LoadTest \
  http://$N:8080 "${1:-60}" "${2:-100}" "${3:-500}" "${4:-4}" "${5:-2}"
docker stats --no-stream --format 'server after the test: memory {{.MemUsage}}' $N
docker logs $N 2>&1 | grep '"error"' | head -5 || true
