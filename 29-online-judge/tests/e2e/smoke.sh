#!/usr/bin/env bash
# The journey on the compose stack: every verdict from a real program, a repeated request, a killed sandbox in the middle of a run, a contest with its board.
set -euo pipefail
. "$(dirname "$0")/lib.sh"; E="$HERE/examples"; R=$RANDOM
ready
ANA=$(token "ana$R"); BEN=$(token "ben$R"); ADMIN=$(token admin)
check() { local r; r=$(verdict "$ANA" "$(submit "$ANA" "$3" "$2" "$4")"); expect "$1" "$r"; echo "ok  $1 for $(basename "$4")"; }
check ACCEPTED JAVA tide-marks "$E/TideMarks.java"
check ACCEPTED PYTHON tide-marks "$E/tide_marks.py"
check ACCEPTED PYTHON calm-voyage "$E/calm_voyage.py"
check ACCEPTED PYTHON seed-mixture "$E/seed_mixture.py"
check WRONG_ANSWER PYTHON tide-marks "$E/tide_marks_wrong.py"
check TIME_LIMIT JAVA calm-voyage "$E/CalmVoyageSlow.java"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
echo 'print("no end' > "$T/broken.py"; check COMPILE_ERROR PYTHON tide-marks "$T/broken.py"
echo 'raise ValueError("my mistake")' > "$T/raises.py"; check RUNTIME_ERROR PYTHON tide-marks "$T/raises.py"
A="$HERE/services/runner/src/test/resources/attacks"
check MEMORY_LIMIT JAVA tide-marks "$A/MemoryHog.java"
check OUTPUT_LIMIT PYTHON tide-marks "$A/output_flood.py"

KEY=same$R; a=$(submit "$ANA" tide-marks PYTHON "$E/tide_marks.py"); b=$(submit "$ANA" tide-marks PYTHON "$E/tide_marks.py"); unset KEY
[ "$a" = "$b" ] || fail "the same key made two submissions"; echo "ok  the same request twice is one submission ($a)"
[ "$(curl -s -o /dev/null -w '%{http_code}' "$API/api/v1/submissions/$a" -H "Authorization: Bearer $BEN")" = 404 ] || fail "ben can see ana's program"; echo "ok  somebody else's program is not visible"

docker kill online-judge-sandbox-1-1 >/dev/null                   # one runner loses its sandbox; its agent stops claiming, the other one carries on
id=$(submit "$ANA" tide-marks PYTHON "$E/tide_marks.py"); expect ACCEPTED "$(verdict "$ANA" "$id")"; echo "ok  judged while one sandbox is dead"
docker start online-judge-sandbox-1-1 >/dev/null; ready; echo "ok  the runner is back"

now() { python3 -c 'import datetime,sys; print((datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(minutes=int(sys.argv[1]))).strftime("%Y-%m-%dT%H:%M:%SZ"))' "$1"; }
C=$(send "$ADMIN" POST /api/v1/contests "{\"name\":\"Harbour cup\",\"startsAt\":\"$(now -30)\",\"endsAt\":\"$(now 60)\",\"problems\":[\"tide-marks\",\"calm-voyage\"]}" | field id)
send "$ANA" PUT "/api/v1/contests/$C/registration"; send "$BEN" PUT "/api/v1/contests/$C/registration"
verdict "$ANA" "$(submit "$ANA" tide-marks PYTHON "$E/tide_marks.py" "$C")" >/dev/null
verdict "$BEN" "$(submit "$BEN" tide-marks PYTHON "$E/tide_marks_wrong.py" "$C")" >/dev/null
sed -e 's/levels/heights/g; s/top/peak/g; s/last/when/g' "$E/tide_marks.py" > "$T/copy.py"
verdict "$BEN" "$(submit "$BEN" tide-marks PYTHON "$T/copy.py" "$C")" >/dev/null
sleep 1.2; B=$(get "$ANA" "/api/v1/contests/$C/scoreboard")
[ "$(field rows.0.user <<<"$B")" = "ana$R" ] && [ "$(field rows.1.cells.A.wrong <<<"$B")" = 1 ] || fail "board: $B"; echo "ok  the board: ana first, ben with one wrong attempt"
S=$(get "$ADMIN" "/api/v1/admin/contests/$C/similarity"); [ "$(field A.0.similarity <<<"$S")" = 1.0 ] || fail "similarity: $S"; echo "ok  the renamed copy is found"
echo "SMOKE OK"
