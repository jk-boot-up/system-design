#!/usr/bin/env bash
# The one command for this system.
#   ./run.sh up      build and start two engines, the gateway and PostgreSQL
#   ./run.sh demo    tell the story of an order book in the terminal, including the death of the primary
#   ./run.sh test    unit and container tests of both services, and the smoke test if the stack is up
#   ./run.sh load    measure orders on the running stack, about two minutes
#   ./run.sh bench   measure the core alone, without disk and network
#   ./run.sh down    stop everything and delete its data
set -euo pipefail
cd "$(dirname "$0")"
compose="docker compose -f deploy/compose/compose.yaml"
up() {
  $compose build
  $compose up -d
  printf 'waiting for the gateway '
  for _ in $(seq 1 90); do
    if curl -sf http://127.0.0.1:21501/actuator/health/readiness >/dev/null; then echo ready; echo "open http://127.0.0.1:21501"; return 0; fi
    printf .; sleep 2
  done
  echo; $compose ps; $compose logs --tail 20; return 1
}
case "${1:-}" in
  up) up ;;
  demo) exec tests/e2e/demo.sh ;;
  test)
    (cd services/matching-engine && ./gradlew test -PwithContainers --console=plain)
    (cd services/exchange-gateway && ./gradlew test -PwithContainers --console=plain)
    if curl -sf http://127.0.0.1:21501/actuator/health/readiness >/dev/null; then tests/e2e/smoke.sh; else echo "The stack is not up: the smoke test was left out."; fi ;;
  load) exec tests/performance/load.sh ;;
  bench) cd services/matching-engine && exec ./gradlew bench -q --console=plain ;;
  down) $compose --profile load --profile metrics down -v --remove-orphans ;;
  *) sed -n '2,8p' "$0"; exit 64 ;;
esac
