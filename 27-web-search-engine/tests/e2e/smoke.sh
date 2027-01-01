#!/usr/bin/env bash
# A journey on the running stack: search, phrase, spelling, freshness, a stalled copy, a dead copy, a dead shard, recovery, a stopped database.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); . "$HERE/lib.sh"
fail() { echo "FAIL: $*" >&2; exit 1; }
is() { [ "$2" = "$3" ] || fail "$1: expected '$3', got '$2'"; echo "ok   $1"; }
restore() { for p in 21710 21711 21712 21713; do fault $p 0 0 || true; done; wake postgres leaf-0a leaf-1a leaf-1b || true; for p in 21710 21712 21713; do ready $p; done; }
trap restore EXIT
for p in 21700 21710 21711 21712 21713; do ready $p; done

is "both shards answer" "$(search 'lantern wick' | field "(a['partial'], a['shardsAnswered'], len(a['results']))")" "(False, 2, 10)"
words=$(search 'lantern wick' | field "a['matched']"); phrase=$(search '"lantern wick"' | field "a['matched']")
[ "$phrase" -gt 0 ] && [ "$phrase" -lt "$words" ] || fail "phrase $phrase, words $words"; echo "ok   the phrase is stricter than its words ($phrase of $words pages)"
is "a wrong spelling is corrected" "$(search 'telescpoe' | field "a['searchedFor']")" telescope
is "markup in the query is refused politely" "$(curl -s -o /dev/null -w '%{http_code}' -G "$R/v1/search" --data-urlencode 'q=<>')" 400
is "a stranger may not change pages" "$(curl -s -o /dev/null -w '%{http_code}' -X PUT "$R/v1/pages" -H "$JSON" -d '{}')" 400
is "a wrong token is refused" "$(curl -s -o /dev/null -w '%{http_code}' -X DELETE "$R/v1/pages?url=https://x.test/&crawledAt=1" -H 'Authorization: Bearer nope')" 401

word="fresh$(now_ms)"; url="https://smoke.test/$word"; t0=$(now_ms)
is "a new page is accepted" "$(put "$url" 'Smoke page' "the $word appears" "$t0" | field "a['outcome']")" CREATED
for _ in $(seq 1 100); do [ "$(search "$word" | field "a['matched']")" = 1 ] && break; sleep 0.05; done
is "it can be found" "$(search "$word" | field "a['matched']")" 1; echo "     after $(( $(now_ms) - t0 )) ms"
is "the same crawl again changes nothing" "$(put "$url" 'Smoke page' "the $word appears" "$t0" | field "a['outcome']")" UNCHANGED

fault 21710 300 1
slow=0; late=0; for _ in $(seq 1 15); do ms=$(search 'harbour crane tide' | field "int(a['tookMs'])"); [ "$ms" -gt "$slow" ] && slow=$ms; [ "$ms" -ge 290 ] && late=$((late + 1)); done || true
[ "$late" -le 1 ] || fail "a copy that stalls for 300 ms is visible in $late of 15 searches"; echo "ok   one copy stalls for 300 ms: $late of 15 searches waited for it, the slowest took $slow ms"
fault 21710 0 0

compose stop -t 1 leaf-0a >/dev/null 2>&1
is "one copy dead: complete answers" "$(for _ in 1 2 3 4 5; do search 'coffee roast' | field "a['partial']"; done | sort -u)" False
late="late$(now_ms)"; put "https://smoke.test/$late" 'While away' "$late" "$(now_ms)" >/dev/null
compose stop -t 1 leaf-1a leaf-1b >/dev/null 2>&1
is "a whole shard dead: half an answer, and it says so" "$(search 'coffee roast' | field "(a['partial'], a['shardsAnswered'], len(a['results']) > 0)")" "(True, 1, True)"
wake leaf-0a leaf-1a leaf-1b; for p in 21710 21712 21713; do ready $p; done
# The pause of the circuit breaker is two seconds, and a program that has just started is slow. So this waits, and says how long it took.
t0=$(now_ms); good=0
while [ $good -lt 5 ] && [ $(( $(now_ms) - t0 )) -lt 20000 ]; do
  if [ "$(search 'coffee roast' | field "(a['partial'], a['shardsAnswered'])")" = "(False, 2)" ]; then good=$((good + 1)); else good=0; fi; sleep 0.2
done
echo "     five complete answers in a row $(( $(now_ms) - t0 )) ms after the leaves said they were ready"
is "all copies are back and complete" "$(search 'coffee roast' | field "(a['partial'], a['shardsAnswered'])")" "(False, 2)"
# The two leaves may have swapped their addresses. The root then refuses to use them until it has looked up their names again.
positions() { curl -s "$R/v1/status" -H "$ADMIN" | field "len(set((r['leaf'] or {}).get('sequence') for r in a[0]))"; }
for _ in $(seq 1 30); do [ "$(positions)" = 1 ] && break; sleep 0.5; done
is "the copy that was away has the page written meanwhile" "$(curl -s "$R/v1/status" -H "$ADMIN" | field "len(set((r['leaf'] or {}).get('sequence') for r in a[0]))")" 1

compose stop -t 1 postgres >/dev/null 2>&1
is "without the database: searching works" "$(search 'glacier moraine' | field "a['partial']")" False
is "without the database: page changes are refused for now" "$(put https://smoke.test/x t b 1 | field "a['status']")" 503
echo "SMOKE OK"
