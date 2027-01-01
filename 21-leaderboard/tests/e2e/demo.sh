#!/usr/bin/env bash
# The story of the system in the terminal. The game is called Kite Harbour; it exists only here.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
title() { printf '\n\033[1m== %s\033[0m\n   %s\n' "$1" "$2"; }
show() { # the rows of an answer, one per line
  tr '{' '\n' < "$BODY" | sed -n 's/^"rank":\([0-9]*\),"player":"\([^"]*\)","score":\([0-9]*\),"reachedAt":"\([^"]*\)".*/\1 \2 \3 \4/p' \
    | while read -r r p s t; do printf '   %5s  %-16s %7s  %s\n' "$r" "$p" "$s" "$t"; done
  printf '   answered from: %s\n' "$(sed -n 's/.*"source":"\([a-z]*\)".*/\1/p' "$BODY")"
}
R=$RANDOM; mira=mira-$R; otto=otto-$R; zuri=zuri-$R; ivo=ivo-$R; B=$N1/api/v1/boards/daily
wait_for 60 UP "$N1/actuator/health/readiness" || fail "not ready; run ./run.sh up"

title "Two equal scores" "Otto reaches 840 first, Mira a second later. Zuri has more. The earlier of the equal ones is ahead."
play $N1 $otto 840 >/dev/null; sleep 1.1; play $N2 $mira 840 >/dev/null; play $N1 $zuri 910 >/dev/null
call GET "$B/players/$mira/neighbours?radius=2" >/dev/null; show

title "The answer got lost" "The phone of Mira never saw the reply and sends the same run again, to another node. The run counts once."
T=$(token $mira); call POST "$N1/api/v1/runs" "$T" >/dev/null; RUN=$(field token); SCORE=$(score_json "$RUN" 905)
for n in $N1 $N2; do printf '   %s -> HTTP %s, improved boards: %s\n' "$n" "$(call POST $n/api/v1/scores "$T" "$SCORE")" "$(sed -n 's/.*"improvedBoards":\(\[[^]]*\]\).*/\1/p' "$BODY")"; done

title "Two million points in no time" "The game gives at most 500 points a second. The score is accepted politely, but it waits for a moderator."
printf '   HTTP %s, status %s\n' "$(play $N1 $ivo 2000000)" "$(field status)"
printf '   on the board: HTTP %s\n' "$(call GET "$B/players/$ivo")"

title "Redis loses everything" "Both Redis servers are emptied. The board is answered from PostgreSQL until the shards are filled again."
$COMPOSE exec -T redis-a redis-cli FLUSHALL >/dev/null; $COMPOSE exec -T redis-b redis-cli FLUSHALL >/dev/null
i=0; while [ $i -lt 20 ]; do
  call GET "$B/players/$otto?rank=exact" >/dev/null; s=$(sed -n 's/.*"source":"\([a-z]*\)".*/\1/p' "$BODY"); printf '   after %s.%s s: %s\n' $((i * 3 / 10)) $((i * 3 % 10)) "$s"
  [ $i -gt 1 ] && [ "$s" = shards ] && break; sleep 0.3; i=$((i + 1))
done
call GET "$B/players/$mira/neighbours?radius=2" >/dev/null; show

title "A banned player" "Zuri is banned. The score disappears from every open board, and a score that is still on its way cannot bring it back."
call POST "$N1/api/v1/admin/players/$zuri/ban" "$(token admin)" >/dev/null; printf '   %s\n' "$(cat "$BODY")"
call GET "$B/players/$mira/neighbours?radius=2" >/dev/null; show

title "Counted and estimated" "The same rank, once by asking every shard, once from a summary in memory. With a million players (./run.sh load) the difference matters."
sleep 6
for m in exact approx; do call GET "$B/players/$otto?rank=$m" >/dev/null; printf '   %-7s rank %s, may be off by %s percent\n' $m "$(field rank)" "$(field marginPercent)"; done
echo; echo "Look around: $N1   Stop with: ./run.sh down"
