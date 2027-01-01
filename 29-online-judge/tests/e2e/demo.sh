#!/usr/bin/env bash
# Tells the story in the terminal.
set -euo pipefail
. "$(dirname "$0")/lib.sh"; E="$HERE/examples"; ready
say() { printf '\n\033[1m%s\033[0m\n' "$1"; [ -z "${2:-}" ] || echo "  $2"; }
R=$RANDOM; ANA=$(token "ana$R"); GREEDY=$(token "greedy$R"); ADMIN=$(token admin)
show() { verdict "$ANA" "$(submit "$ANA" "$1" "$2" "$3")" | line; }

say "A correct program" "Compiled in the cage, then ten tests shared by two runners."
show tide-marks JAVA "$E/TideMarks.java"
say "One wrong comparison" "The lowest failing test is reported, whichever runner finished first."
show tide-marks PYTHON "$E/tide_marks_wrong.py"
say "Correct but slow" "It looks at every start and every end: billions of steps on the large tests."
show calm-voyage JAVA "$E/CalmVoyageSlow.java"
say "The same problem with two queues" "Linear time; even the slower language passes."
show calm-voyage PYTHON "$E/calm_voyage.py"

say "A hostile program tries to reach the network"
python3 - "$HERE/services/runner/src/test/resources/attacks/network.py" > /tmp/judge-demo.$$ <<'P'
import sys
print(open(sys.argv[1]).read() + "\nraise SystemExit('shown because test 1 is a sample; see above')")
P
trap 'rm -f /tmp/judge-demo.$$' EXIT
show tide-marks PYTHON /tmp/judge-demo.$$
say "A hostile program starts processes without end" "The kernel gives it 64 at most, the watch adds up their memory, and all of them are killed at once."
show tide-marks PYTHON "$HERE/services/runner/src/test/resources/attacks/spawner.py"

say "One person sends thirty programs, another sends one" "Fair queueing: the single program does not wait behind the thirty."
for i in $(seq 1 30); do submit "$GREEDY" tide-marks PYTHON "$E/tide_marks.py" > /tmp/judge-demo.$$; done; last=$(cat /tmp/judge-demo.$$)
s=$(python3 -c 'import time;print(time.time())'); verdict "$ANA" "$(submit "$ANA" tide-marks PYTHON "$E/tide_marks.py")" | line
python3 -c "import time;print('  the single program waited %.1f seconds' % (time.time()-$s))"
echo "  still waiting for the thirty: $(get "$ADMIN" /api/v1/admin/queue)"
verdict "$GREEDY" "$last" >/dev/null; python3 -c "import time;print('  the last of the thirty was done after %.1f seconds' % (time.time()-$s))"
