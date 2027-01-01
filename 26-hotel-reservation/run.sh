#!/usr/bin/env bash
# ./run.sh up | demo | test | load | down
set -euo pipefail
cd "$(dirname "$0")"
compose="docker compose -f deploy/compose/compose.yaml"
case "${1:-help}" in
  up)   $compose build && $compose up -d --wait; echo "ready: http://localhost:21681 and http://localhost:21682" ;;
  demo) bash tests/e2e/smoke.sh ;;
  test) (cd services/payment-simulator && ./gradlew test) && (cd services/reservation-service && ./gradlew test -PwithContainers) ;;
  load) java -Xmx256m tests/performance/LoadTest.java "${@:2}" ;;
  down) $compose down -v --remove-orphans ;;
  *)    echo "usage: ./run.sh up | demo | test | load | down" >&2; exit 64 ;;
esac
