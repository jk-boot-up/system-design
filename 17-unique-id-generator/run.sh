#!/usr/bin/env bash
# The one command of this system:
#   ./run.sh up        build and start PostgreSQL and two id nodes (about 900 MB at most)
#   ./run.sh demo      tell the story in the terminal
#   ./run.sh test      unit and container tests, then the smoke test if the stack is up
#   ./run.sh load      about one minute of load on both nodes
#   ./run.sh bench     cost of one identifier inside the process (JMH)
#   ./run.sh locality  B-tree insertion locality in PostgreSQL (a few minutes)
#   ./run.sh down      stop everything and delete its data
set -euo pipefail
cd "$(dirname "$0")"
dc() { docker compose -f deploy/compose/compose.yaml "$@"; }
case "${1:-}" in
  up) dc up -d --build --wait; echo "nodes: http://127.0.0.1:20781 and http://127.0.0.1:20782   PostgreSQL: 127.0.0.1:20732" ;;
  demo) tests/e2e/demo.sh ;;
  test) (cd services/id-service && ./gradlew test -PwithContainers)
        if curl -fs -m 3 http://127.0.0.1:20781/actuator/health/readiness > /dev/null; then tests/e2e/smoke.sh; else echo "stack is not up: smoke test skipped"; fi ;;
  load) shift; dc --profile load run --rm --no-deps -T loader "$@" 2>&1 | grep -v "^Picked up" ;;
  bench) (cd services/id-service && ./gradlew microbench) ;;
  locality) tests/performance/locality.sh ;;
  down) dc --profile bench --profile load down -v --remove-orphans ;;
  *) sed -n '2,9p' "$0" | cut -c3-; exit 64 ;;
esac
