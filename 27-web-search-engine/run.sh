#!/usr/bin/env bash
# The one command:  ./run.sh up | demo | test | smoke | bench | load | down
#   up     builds and starts the stack: http://localhost:21700
#   demo   tells the story in the terminal (starts the stack when needed)
#   test   unit tests, then the tests with containers
#   smoke  checks a whole journey on the running stack
#   bench  the hand-written index next to Lucene, without containers
#   load   about a minute of load: normal, stalls without hedging, stalls with hedging
#   down   stops the stack and removes its data
set -euo pipefail
cd "$(dirname "$0")"
compose() { docker compose -f deploy/compose/compose.yaml "$@"; }
R=http://localhost:21700
up() { compose up -d --build --wait root; echo "ready: $R"; }
running() { curl -sf "$R/actuator/health/readiness" >/dev/null 2>&1; }

case "${1:-}" in
  up) up ;;
  demo) running || up; bash tests/e2e/demo.sh ;;
  test) (cd services/search-service && ./gradlew test && ./gradlew test -PwithContainers) ;;
  smoke) bash tests/e2e/smoke.sh ;;
  bench) (cd services/search-service && ./gradlew bench) ;;
  load) running || up; shift; compose --profile load run --rm -T loader "$@" 2>&1 | grep -v "^Picked up" ;;
  down) compose --profile load down -v --remove-orphans ;;
  *) sed -n '2,9p' "$0"; exit 64 ;;
esac
