#!/usr/bin/env bash
# Sends every hostile sample through the front door, as a contestant would. Each must get an ordinary verdict, and an honest program must pass right after it.
# The samples run only inside the sandbox containers.
set -euo pipefail
. "$(dirname "$0")/lib.sh"; ready
T=$(token "mallory$RANDOM"); A="$HERE/services/runner/src/test/resources/attacks"
for f in "$A"/*.py "$A"/*.java; do
  l=PYTHON; case "$f" in *.java) l=JAVA ;; esac
  r=$(verdict "$T" "$(submit "$T" tide-marks $l "$f")"); v=$(field verdict <<<"$r")
  [ "$v" != ACCEPTED ] && [ "$v" != INTERNAL_ERROR ] || fail "$(basename "$f") got $v"
  h=$(verdict "$T" "$(submit "$T" tide-marks PYTHON "$HERE/examples/tide_marks.py")"); expect ACCEPTED "$h"
  printf '%-22s %-14s then an honest program: ACCEPTED\n' "$(basename "$f")" "$v"
done
echo "ATTACKS CONTAINED"
