#!/usr/bin/env bash
# Runs the tests of the three builds one after the other. Arguments go to Gradle: ./test.sh -PwithContainers
set -euo pipefail
cd "$(dirname "$0")"
for build in cache-client cache-node catalog-api; do
  [ -f "$build/build.gradle.kts" ] || continue
  echo "== $build"; ( cd "$build" && ./gradlew --console=plain test "$@" )
done
