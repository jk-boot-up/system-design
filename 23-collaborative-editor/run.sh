#!/usr/bin/env bash
# One command for everything:  ./run.sh up | demo | test | load | down
set -euo pipefail
cd "$(dirname "$0")"
stack() { docker compose -f deploy/compose/compose.yaml "$@"; }
case "${1:-}" in
  up)   stack up -d --build --wait
        echo "Open http://localhost:21310/ — and http://localhost:21311/ in a second window, for the other server." ;;
  demo) bash tests/e2e/smoke.sh --aloud ;;
  test) (cd services/editor-service && ./gradlew test -PwithContainers); node --test tests/browser/*.test.mjs ;;
  load) shift; node tests/performance/load.mjs "$@" ;;
  down) stack down -v ;;
  *)    echo "usage: ./run.sh up | demo | test | load [--docs 40 --pens 5 --keys 5 --seconds 60] | down" >&2; exit 64 ;;
esac
