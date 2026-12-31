#!/usr/bin/env bash
# Runs a heavy command when the computer has room for it, so that many systems can be built side by side on 8 GB of memory.
#   tools/systemkit/heavy.sh gradle ./gradlew test        at most two builds at a time
#   tools/systemkit/heavy.sh docker ./gradlew test -PwithContainers      containers, compose stacks, load tests: one at a time
#   tools/systemkit/heavy.sh browser tools/docs.sh        diagrams and walkthrough checks: one at a time
# It waits for a free place, then runs the command in the current folder and returns its exit code.
set -uo pipefail
kind=${1:?gradle, docker or browser}; shift
case $kind in gradle) places=2 ;; docker|browser) places=1 ;; *) echo "unknown kind: $kind" >&2; exit 64 ;; esac
dir="${TMPDIR:-/tmp}/systemkit-places"; mkdir -p "$dir"
export GRADLE_OPTS="${GRADLE_OPTS:--Dorg.gradle.daemon=false -Dorg.gradle.workers.max=2 -Dorg.gradle.jvmargs=-Xmx512m}"
export COMPOSE_PARALLEL_LIMIT=1
take() { # file, command...: 75 means the place is taken; the command's own code is kept in a file
  local f=$1 code; shift
  code=$(mktemp "$dir/code.XXXXXX")
  if command -v lockf >/dev/null; then lockf -k -s -t 0 "$f" bash -c '"${@:2}"; echo $? > "$1"' _ "$code" "$@"
  else flock -n -E 75 "$f" bash -c '"${@:2}"; echo $? > "$1"' _ "$code" "$@"; fi
  if [ -s "$code" ]; then result=$(cat "$code"); rm -f "$code"; return 0; fi
  rm -f "$code"; return 75
}
said=
while :; do
  for p in $(seq 1 $places); do take "$dir/$kind.$p" "$@" && exit "$result"; done
  [ -n "$said" ] || { echo "[heavy] waiting for a free $kind place" >&2; said=1; }
  sleep $((2 + RANDOM % 4))
done
