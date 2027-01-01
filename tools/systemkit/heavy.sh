#!/usr/bin/env bash
# Runs a heavy command when the computer has room for it, so that many systems can be built side by side on 8 GB of memory.
#   tools/systemkit/heavy.sh gradle ./gradlew test                           two at a time
#   tools/systemkit/heavy.sh containers ./gradlew test -PwithContainers      Testcontainers suites: two at a time
#   tools/systemkit/heavy.sh docker tests/stack.sh                           image builds, compose stacks, load tests: alone
#   tools/systemkit/heavy.sh browser tools/docs.sh                           one at a time
#   tools/systemkit/heavy.sh status                                          who runs and who waits
# Places are given in the order of asking. A command that takes too long is stopped with exit code 124 (HEAVY_MINUTES changes the limit).
export GRADLE_OPTS="${GRADLE_OPTS:--Dorg.gradle.daemon=false -Dorg.gradle.workers.max=2 -Dorg.gradle.jvmargs=-Xmx512m}"
export COMPOSE_PARALLEL_LIMIT=1
exec python3 "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/heavy.py" "$@"
