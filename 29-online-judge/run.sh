#!/usr/bin/env bash
# The one command for this system:  ./run.sh up | demo | smoke | attack | test | load | down
set -euo pipefail
cd "$(dirname "$0")"
compose() { docker compose -f deploy/compose/compose.yaml "$@"; }
case "${1:-}" in
  up)     compose up -d --build --wait; echo; echo "Open http://localhost:21980 and sign in with any name." ;;
  demo)   bash tests/e2e/demo.sh ;;
  attack) bash tests/e2e/attack.sh ;;
  test)   (cd services/judge-service && ./gradlew test -PwithContainers); (cd services/runner && ./gradlew test -PwithContainers) ;;
  smoke)  bash tests/e2e/smoke.sh ;;
  load)   bash tests/performance/run.sh ;;
  down)   compose --profile load down -v --remove-orphans ;;
  *)      echo "usage: ./run.sh up | demo | smoke | attack | test | load | down" >&2; exit 64 ;;
esac
