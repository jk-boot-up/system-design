#!/usr/bin/env bash
# Journey on the compose stack: ties, a retry through the other node, an impossible score and its review, a ban, a stopped Redis and its recovery.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
wait_for 60 UP "$N1/actuator/health/readiness" && wait_for 60 UP "$N2/actuator/health/readiness" || fail "the nodes are not ready"
R=$RANDOM$RANDOM; ada=ada-$R; bo=bo-$R; cy=cy-$R; B=$N1/api/v1/boards/daily
expect() { [ $# = 3 ] || fail "expect takes three values: $*"; [ "$2" = "$3" ] || fail "$1: expected $3, got $2"; echo "ok   $1"; }
rank() { call GET "$1/api/v1/boards/daily/players/$2?rank=exact" >/dev/null; field rank; }

expect "a score through node one is counted" "$(play $N1 $ada 990)" 201
sleep 1.1
expect "an equal score a second later, through node two" "$(play $N2 $bo 990)" 201
a=$(rank $N2 $ada); b=$(rank $N1 $bo)
[ "$b" -gt "$a" ] || fail "the later of two equal scores must be behind: $a and $b"; echo "ok   the earlier score is ahead (ranks $a and $b), seen from both nodes"

T=$(token $cy); call POST "$N1/api/v1/runs" "$T" >/dev/null; RUN=$(field token)
HONEST=$(score_json "$RUN" 500); BETTER=$(score_json "$RUN" 999)
expect "a run is handed in" "$(call POST "$N1/api/v1/scores" "$T" "$HONEST")" 201
expect "the same run again, through the other node, changes nothing" "$(call POST "$N2/api/v1/scores" "$T" "$HONEST")" 200
expect "the same run with a better score is refused" "$(call POST "$N2/api/v1/scores" "$T" "$BETTER")" 409

expect "an impossible score is set aside" "$(play $N1 $cy 2000000)" 202
ID=$(field runId); ADMIN=$(token admin)
call GET "$B/players/$cy" >/dev/null; expect "the board still shows the honest score" "$(field score)" 500
expect "a moderator rejects it" "$(call POST "$N1/api/v1/admin/reviews/$ID" "$ADMIN" '{"approve":false}')" 200
call GET "$B/players/$ada/neighbours?radius=2" >/dev/null; grep -q "$ada" "$BODY" && grep -q "$bo" "$BODY" || fail "neighbours"; echo "ok   neighbours are next to each other"

expect "a player is banned" "$(call POST "$N2/api/v1/admin/players/$cy/ban" "$ADMIN")" 200
expect "and is gone from the board" "$(call GET "$B/players/$cy?rank=exact")" 404
expect "and cannot start a run" "$(call POST "$N1/api/v1/runs" "$T")" 403

trap '$COMPOSE start redis-b >/dev/null 2>&1; rm -f "$BODY"' EXIT
$COMPOSE stop -t 1 redis-b >/dev/null 2>&1
wait_for 10 '"source":"database"' "$B/top" || fail "no fallback"; echo "ok   with one Redis stopped the board comes from the database"
for i in 1 2 3 4 5 6; do c=$(play $N1 late$i-$R 60$i); [ "$c" = 201 ] || fail "a score during the outage: $c"; done
echo "ok   six scores were taken during the outage"
expect "a rank is still answered" "$(call GET "$B/players/$ada?rank=exact")" 200
$COMPOSE start redis-b >/dev/null 2>&1
wait_for 40 '"source":"shards"' "$B/top" || fail "the shards were not filled again"; echo "ok   Redis came back empty and was filled again"
for i in 1 2 3 4 5 6; do call GET "$B/players/late$i-$R?rank=exact" >/dev/null; [ "$(field score)" = 60$i ] || fail "late$i is missing"; done
echo "ok   all six scores of the outage are on the board"
call GET "$B/players/$cy" >/dev/null; expect "the banned player did not come back" "$(field code)" player-not-ranked
echo "SMOKE OK"
