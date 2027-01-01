#!/usr/bin/env bash
# Fills the boards, lets the shards be rebuilt from them (timed by the service itself), compares SQL ranks, then runs the load for about a minute.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); . "$here/../e2e/lib.sh"
sql() { $COMPOSE exec -T postgres psql -U leaderboard -d leaderboard -qAt "$@"; }
if [ "$(sql -c "SELECT count(*) FROM board_best")" -lt 1000000 ]; then echo "filling in 1.4 million results ..."; sql < "$here/seed.sql" >/dev/null; fi
$COMPOSE exec -T redis-a redis-cli FLUSHALL >/dev/null; $COMPOSE exec -T redis-b redis-cli FLUSHALL >/dev/null
sleep 3
wait_for 120 '"source":"shards"' "$N1/api/v1/boards/season/players/player-1?rank=exact" || fail "the shards were not filled"
echo "-- filling the shards"; $COMPOSE logs --no-log-prefix leaderboard-1 leaderboard-2 2>&1 | grep "filled shards" | sed 's/.*filled/filled/' | awk '{ for (i = 1; i < NF; i++) if ($i == "with" && $(i + 1) + 0 > most) { most = $(i + 1) + 0; line = $0 } } END { print line }'
for r in redis-a redis-b; do $COMPOSE exec -T $r redis-cli INFO memory | tr -d '\r' | sed -n "s/^used_memory_human:/memory of $r: /p"; done
sql -c "SELECT 'board_best: ' || count(*) || ' rows, table ' || pg_size_pretty(pg_table_size('board_best')) || ', indexes ' || pg_size_pretty(pg_indexes_size('board_best')) FROM board_best"
echo "-- the rank by counting in PostgreSQL (EXPLAIN ANALYZE, season with a million players)"
for place in 100 10000 100000 500000 990000; do
  sql -c "SELECT sort_key, player_id FROM board_best WHERE board_id LIKE 'season-%' ORDER BY board_id, sort_key DESC, player_id DESC OFFSET $place LIMIT 1" | { IFS='|' read -r key player
    printf 'rank %7s: ' "$place"
    q="EXPLAIN (ANALYZE, TIMING OFF) SELECT count(*) FROM board_best WHERE board_id = (SELECT max(id) FROM board WHERE kind = 'SEASON') AND (sort_key, player_id) > ($key, '$player')"
    sql -c "$q" -c "$q" | sed -n 's/Execution Time: //p' | tail -1; }
done
sleep 6      # one summary of the full boards
java "$here/Load.java" "$N1" "$N2"
