#!/usr/bin/env bash
# Starts a PostgreSQL with a small cache, fills one table for each kind of identifier, prints what the index cost, and removes the database again.
#   tests/performance/locality.sh [rows, default 2000000]
set -euo pipefail
cd "$(dirname "$0")/../.."
dc() { docker compose -f deploy/compose/compose.yaml --profile bench "$@"; }
trap 'dc rm --stop --force --volumes bench-postgres || true' EXIT
dc up -d --wait bench-postgres
(cd services/id-service && ./gradlew -q locality --args="${1:-2000000}")     # a subshell: the trap needs this folder
