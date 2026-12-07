# 0. The web crawler: frontier, politeness and the crawl loop

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), `tests/e2e/smoke.sh`, `application.yml`.
Acronyms spelled out: URL, HTML (Hypertext Markup Language), HTTP, API, SSRF (server-side request forgery), REST not used.

## Scene 1: Opening (20 s)
**On screen:** title; a page with links spreading to other pages.
**Narration:** This video is presented by Jayasekhar Konduru. A web crawler starts from a few pages, reads the links on them, and follows those links, again and again. Search engines work this way. It is easy to write badly, and surprisingly hard to write well. Let us see the whole design in one pass.

## Scene 2: Four jobs (60 s)
**On screen:** four boxes: WHAT NEXT (frontier), HAVE WE SEEN IT (Bloom filter), MAY WE (robots.txt, safety), FETCH (fetcher with limits).
**Narration:** A crawler has four jobs. Decide what to fetch next. Remember what it has already seen. Check that it is allowed, and safe, to fetch. And fetch, within strict limits. Each job is one small class in the code.

## Scene 3: Starting a crawl (80 s)
**On screen:** THE REQUEST: `POST /api/v1/crawls` `{"seeds":["http://site/"],"maxDepth":5,"maxPages":100}` to port 19481. THE RESULT: `202` and a crawl id; later `GET /api/v1/crawls/{id}` → `state: COMPLETED`, `pagesFetched: 30`, `skipped: {robots: 1}`.
**Narration:** Here is the request. Seeds, a depth limit, and a page limit. [pause] Here is the result. The service answers two zero two at once, with a crawl id. The crawl runs in the background. Polling shows the state, the pages fetched, and why others were skipped.

## Scene 4: The loop (110 s)
**On screen:** loop diagram: Frontier.next → robots check → guard → fetch → extract links → normalise → Bloom filter → Frontier.offer. Eight workers.
**Narration:** Eight workers, each a lightweight thread, repeat one loop. Ask the frontier for a page that may be fetched now. Check robots dot t x t. Check the address is safe. Fetch it, within a size limit. Read the links on the page. Clean each link into one standard form. Skip the ones already seen. Give the new ones to the frontier. [pause] The loop ends when the frontier is empty, or the page limit is reached.

## Scene 5: The test that proves it (80 s)
**On screen:** a synthetic site: an index and thirty pages, p1 to p30; `robots.txt` disallows `/p13.html`. Output: `fetched 30 pages, robots honoured, no duplicates`, `SMOKE OK`.
**Narration:** The compose stack includes a small test site. An index and thirty pages, linked in a web, with a robots file that forbids one of them. The test starts a crawl and waits. Thirty one pages exist, one is forbidden, so it checks that thirty were fetched, that the forbidden one was counted as skipped, and that no page was fetched twice. It passes.

## Scene 6: What this version is (70 s)
**On screen:** limits: 8 workers, max 10,000 pages, depth 10, body 1 MiB, 4 crawls at once; "one process, memory only".
**Narration:** Be clear about what this is. One process. All state is in memory, so a restart loses running crawls. Limits protect it: ten thousand pages and ten levels at most, one mebibyte per page, four crawls at once. [pause] No throughput was measured. A laptop cannot offer many independent sites honestly. The design for many machines is described, and not built.

## Scene 7: Closing (20 s)
**Narration:** What next, seen before, allowed, and safe. Four questions, asked for every page. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
