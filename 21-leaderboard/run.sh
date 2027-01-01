#!/usr/bin/env bash
# The one command of this system:
#   ./run.sh up      build and start PostgreSQL, two Redis servers and two service nodes; then open http://localhost:21181
#   ./run.sh demo    the story in the terminal (starts the stack if needed)
#   ./run.sh test    unit tests, then integration tests in containers
#   ./run.sh smoke   the checked journey, with one Redis stopped on the way
#   ./run.sh load    fills in a million players and measures for about a minute (needs Java 25 on this computer)
#   ./run.sh down    stop everything and delete the data
set -euo pipefail
cd "$(dirname "$0")"
compose() { docker compose -f deploy/compose/compose.yaml "$@"; }
case "${1:-help}" in
  up)    compose up -d --build --wait && echo "Ready: http://localhost:21181 and http://localhost:21182" ;;
  demo)  compose up -d --wait && bash tests/e2e/demo.sh ;;
  test)  cd services/leaderboard-service && ./gradlew test -PwithContainers ;;
  smoke) compose up -d --wait && bash tests/e2e/smoke.sh ;;
  load)  compose up -d --wait && bash tests/performance/load.sh ;;
  down)  compose down -v ;;
  *)     sed -n '2,9p' "$0"; exit 64 ;;
esac
