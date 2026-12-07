#!/usr/bin/env bash
# Crawls the 30-page test site on the compose stack: robots.txt is honoured, every other page is fetched exactly once, and the
# crawl finishes by itself. (The SSRF guard is covered by UrlGuardTest: this stack opts out of it to reach the private test site.)
set -euo pipefail
API=${CRAWLER:-http://localhost:19481}
fail() { echo "FAIL: $*" >&2; exit 1; }
for _ in $(seq 1 60); do curl -sf "$API/actuator/health/readiness" >/dev/null && break; sleep 2; done
r=$(curl -sf -X POST "$API/api/v1/crawls" -H 'Content-Type: application/json' -d '{"seeds":["http://site/"],"maxDepth":5,"maxPages":100}') || fail "start"
id=$(sed -n 's/.*"id":"\([^"]*\)".*/\1/p' <<<"$r"); [ -n "$id" ] || fail "no id: $r"
for _ in $(seq 1 120); do s=$(curl -sf "$API/api/v1/crawls/$id"); grep -q '"state":"RUNNING"' <<<"$s" || break; sleep 1; done
grep -q '"state":"COMPLETED"' <<<"$s" || fail "not completed: $s"
fetched=$(sed -n 's/.*"pagesFetched":\([0-9]*\).*/\1/p' <<<"$s")
# index + 30 pages, minus p13 (robots) = 30 fetched
[ "$fetched" = 30 ] || fail "expected 30 pages, got $fetched: $s"
grep -q '"robots":1' <<<"$s" || fail "robots exclusion not counted: $s"
pages=$(curl -sf "$API/api/v1/crawls/$id/pages?limit=1000")
[ "$(grep -o '"url":"[^"]*"' <<<"$pages" | sort | uniq -d | wc -l)" = 0 ] || fail "a page was fetched twice"
grep -q 'p13.html' <<<"$pages" && fail "p13 is disallowed by robots.txt but was fetched"
echo "fetched $fetched pages, robots honoured, no duplicates"
echo "SMOKE OK"
