# 0. Typeahead: the read path, the write path, the edge

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), `application.yml`, `deploy/compose/nginx.conf`.
Acronyms spelled out: API, HTTP, ETag (E tag), JSON, ID (I D).

## Scene 1: Opening (20 s)
**On screen:** title; a search box with "new y" typed.
**Narration:** This video is presented by Jayasekhar Konduru. You type three letters in a search box, and suggestions appear before you finish. This must answer on every key press, for millions of people. Let us see how it is built.

## Scene 2: Two paths (90 s)
**On screen:** READ: `GET /api/v1/suggest?q=new%20y&limit=10` → `{prefix:"new y", suggestions:[{text:"new york", score:…}, …], version}`. WRITE: `POST /api/v1/searches {"q":"new york"}` → `202 {status:"counted"}`.
**Narration:** There are two paths. The read path gives suggestions for a prefix. It is public, with no sign in. The write path records a completed search. It needs a token. [pause] The two meet in the middle: today's searches decide tomorrow's suggestions.

## Scene 3: The read path (100 s)
**On screen:** browser → edge :20380 (nginx cache) → suggest-1 :20381, suggest-2 :20382 → in-memory trie.
**Narration:** A request meets three layers. The browser may already have the answer. If not, the edge, a cache, may have it. Only a miss reaches a node. A node keeps a trie in memory, a tree of prefixes, where every node already knows its best ten completions. The lookup walks the tree, and reads the answer. It takes well under a microsecond.

## Scene 4: The write path (100 s)
**On screen:** search → throttle per user (30 a minute) → dedupe (same user, same query, 60 s) → count in memory → flush each second → PostgreSQL `query_counts(query, score, total, updated_at)`.
**Narration:** A completed search does not write to the database at once. It is checked. A user may send at most thirty searches a minute, and the same user repeating the same query within a minute counts once. Then it is added to a counter in memory. Once a second the counts are flushed, in one batch. A thousand searches for one query become one row update.

## Scene 5: Closing the loop (80 s)
**On screen:** every 30 s each node checks the data version → if changed, build a new trie from the table → swap. Suggestions lag by up to about 90 s: 30 s rebuild + 30 s edge + 30 s browser.
**Narration:** Every thirty seconds each node checks whether the data changed. If so, it builds a new trie off to the side, and swaps it in. So a new popular query appears after a short delay. Add the edge cache and the browser cache, and the delay can reach about ninety seconds. Suggestions can live with that.

## Scene 6: Safety (50 s)
**On screen:** a query is suggested only above a minimum score (3.0); blocklist removes terms at build time.
**Narration:** Showing one person's typing to others is risky. So a query appears only if enough different people searched for it. And a blocklist removes unwanted phrases. The last video covers both.

## Scene 7: Proof and limits (40 s)
**On screen:** tests: every prefix equals brute force; 3,200 searches with concurrent flushes, none lost. Not built: typo tolerance, personalisation, word-internal matching, load test.
**Narration:** The tests compare every prefix with a slow scan, and lose none of three thousand two hundred searches during flushes. Not built: typo tolerance, personal suggestions, matching inside a query, and a full load test.

## Scene 8: Closing (15 s)
**Narration:** Precompute the answers, cache them everywhere, and count in batches. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
