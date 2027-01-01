#!/usr/bin/env bash
# Tells the story of the system in the terminal. Every number printed comes from the running stack.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); . "$HERE/lib.sh"
trap 'for p in 21710 21711 21712 21713; do fault $p 0 0 || true; done; wake leaf-1a leaf-1b || true' EXIT
say() { printf '\n\033[1m%s\033[0m\n' "$1"; [ $# -lt 2 ] || printf '%s\n' "$2"; }
show() { python3 -c "
import json,sys,re
a=json.load(sys.stdin)
for r in a['results']: print('  %5.2f = words %.2f + links %.2f  %s\n        %s' % (r['score'], r['textScore'], r['linkScore'], r['url'], re.sub('</?em>', '*', r['snippet'])[:110]))
w=a['work']; print('  %s%d pages, %.1f ms, %d pages scored, %d blocks read%s' % ('' if a['matchedExactly'] else 'at least ', a['matched'], a['tookMs'], w['pagesScored'], w['blocksRead'], ', PARTIAL: %d of %d shards' % (a['shardsAnswered'], a['shards']) if a['partial'] else ''))"; }

say "Words and links together" "The score is what the words say (BM25) plus what the links say (PageRank)."
search 'lantern wick' false 3 | show
say "A phrase needs the words side by side"
search '"lantern wick"' false 2 | show
say "A typing mistake" "No page has 'telescpoe'. The dictionary of the index itself knows what is close and common."
search 'telescpoe' false 2 | field "'  showing results for: ' + a['searchedFor']"
say "Common words are nearly free" "'the' is in almost every page. An any-word search asks it last, and drops most pages before that."
curl -s -G "$R/v1/search" --data-urlencode 'q=the violin rosin' -d mode=any -d cache=false -d size=2 | show
say "A page written now is found a moment later"
w="demo$(now_ms)"; t=$(now_ms); put "https://demo.test/$w" 'Brand new' "$w is here" "$t" >/dev/null
until [ "$(search "$w" | field "a['matched']")" = 1 ]; do sleep 0.05; done; echo "  found $(( $(now_ms) - t )) ms after it was sent"
say "One copy stalls for 300 ms in 1 of 5 searches" "The root waits as long as 95 of 100 answers take, then asks the other copy too."
fault 21710 300 0.2; fault 21712 300 0.2
for h in false true; do
  for _ in $(seq 1 60); do curl -s -G "$R/v1/search" --data-urlencode 'q=harbour crane tide' -d cache=false -d hedge=$h; echo; done | python3 -c "
import json,sys
a=[json.loads(l) for l in sys.stdin if l.strip()]; t=sorted(x['tookMs'] for x in a)
print('  hedging %-5s  median %5.1f ms   slowest %5.1f ms   extra calls %d' % ('$h', t[len(t)//2], t[-1], sum(x['work']['hedges'] for x in a)))"
done
fault 21710 0 0; fault 21712 0 0
say "A whole shard is gone" "Half of the pages cannot be found. The answer says so instead of pretending."
compose stop -t 1 leaf-1a leaf-1b >/dev/null 2>&1; search 'coffee roast' false 2 | show
wake leaf-1a leaf-1b; ready 21712; ready 21713; sleep 3
say "Both copies are back" "Each reads the changes it missed; after a trial call the root uses it again."
search 'coffee roast' false 1 | show
say "Try it yourself" "  $R"
