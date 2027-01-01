#!/usr/bin/env bash
# The payment system on this computer.
#   ./run.sh up      build and start everything (about 2.0 GB of memory at most), then open http://localhost:20480
#   ./run.sh demo    the story in the terminal: double presses, lost answers, a killed node, a repaired day
#   ./run.sh test    unit tests of all services, and the tests on real PostgreSQL and Kafka
#   ./run.sh measure the comparisons behind the decision records (about two minutes)
#   ./run.sh load    a minute of load, then the books are checked
#   ./run.sh down    stop and remove everything of this system, its data too
set -euo pipefail
cd "$(dirname "$0")"
compose() { COMPOSE_PARALLEL_LIMIT=1 docker compose -f deploy/compose/compose.yaml "$@"; }
case "${1:-}" in
  up) compose up -d --build --wait --wait-timeout 300; echo "shop http://localhost:20480 · API http://localhost:20481 and :20482 · provider http://localhost:20490" ;;
  demo) STORY=1 bash tests/e2e/smoke.sh ;;
  smoke) bash tests/e2e/smoke.sh ;;
  test) for s in provider-simulator demo-shop; do (cd services/$s && ./gradlew test); done; cd services/payment-service && ./gradlew test -PwithContainers ;;
  measure) cd services/payment-service && ./gradlew test -Pmeasure --rerun-tasks | grep -E 'MEASURED|BUILD|FAILED' ;;
  load) shift; java tests/performance/PaymentLoad.java "$@" ;;
  down) compose down -v --remove-orphans ;;
  *) sed -n '2,8p' "$0"; exit 64 ;;
esac
