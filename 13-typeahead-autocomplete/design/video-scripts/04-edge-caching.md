# 4. Caching at the edge: max-age, stale-while-revalidate, 304

Length: about 7 minutes (about 850 words). Checked against: [ADR 0003](../adr/0003-cache-at-the-edge-not-in-the-node.md), `api/TypeaheadController.java` (`suggest`), `deploy/compose/nginx.conf`, `application.yml` (`cache-max-age: 30s`), test `theSuggestEndpointIsCacheableAndRevalidatesWithAnEtag`, [14 capacity](../14-capacity-and-performance.md).
Acronyms spelled out: CDN, HTTP, ETag (E tag), RTT (round trip time), gzip (said as written).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. The lookup takes under a microsecond. The request around it takes much longer. So the biggest saving is not making the lookup faster. It is making fewer requests reach it.

## Scene 2: Why not cache in the node (60 s)
**On screen:** trie lookup: a walk, under 1 µs. A node-side cache: a hash lookup + invalidation: costs about the same.
**Narration:** A cache inside the node would not help. The lookup is a walk of a few pointers. A cache would cost about the same, and add the problem of keeping it fresh. The cost is the round trip and the request. So the answer must be cacheable by everyone.

## Scene 3: The response headers (100 s)
**On screen:** THE REQUEST: `GET /api/v1/suggest?q=new%20y&limit=10`. THE RESULT: `200`, `Cache-Control: public, max-age=30, stale-while-revalidate=60`, `ETag: W/"<version>"`, `Vary: Accept-Encoding`; body about 600 bytes, compressed below 300.
**Narration:** Here is the request, and here is the answer. It is public, the same for everybody. The browser and any cache may keep it for thirty seconds. After that, for sixty seconds more, a browser that supports it may show the old answer, while fetching a new one in the background. [pause] It carries an E tag, the version of the data. And the body is small, about six hundred bytes, under three hundred when compressed.

## Scene 4: Revalidating with 304 (100 s)
**On screen:** INPUT: after 30 s the edge asks the node: `GET … If-None-Match: W/"v42"`. If the data version is still v42 → `304 Not Modified`, no body, no lookup; the cached entry is renewed. If changed → `200` with the new body.
**Narration:** Here is the input. The cached answer is thirty seconds old. The edge asks the node again, and sends the E tag it has. [pause] If the data has not changed, the node answers three zero four, not modified. There is no body, and no lookup. The cached entry is good for another thirty seconds. [pause] If the data changed, the node sends the new answer. The test checks both: the headers, and the three zero four.

## Scene 5: The edge in miniature (100 s)
**On screen:** nginx :20380: `proxy_cache`, key = URL (prefix and limit), `proxy_cache_valid 200 30s`, `proxy_cache_lock on`, `proxy_cache_revalidate on`, header `X-Cache`. RESULT: first request MISS, second HIT, after expiry a revalidation.
**Narration:** The compose stack has a small edge, an nginx cache in front of both nodes. The cache key is the whole address, so the prefix and the limit are part of it. [pause] The first request for a prefix is a miss. A node answers. The second is a hit, and no node is involved. After thirty seconds, the edge revalidates with the E tag. [pause] A setting called cache lock turns a burst of requests for one new prefix into one request to a node. The answer says miss or hit, in the X Cache header.

## Scene 6: The arithmetic (70 s)
**On screen:** 100,000 requests/s at the edge; 95 % hits → 5,000/s at the nodes; a node: tens of thousands of lookups/s → 2 or 3 nodes. Staleness ≈ 90 s.
**Narration:** Here are the numbers, from the design, not measured. A hundred thousand requests a second at the edge. With ninety five percent hits, nodes see five thousand a second. One node can do tens of thousands of lookups. So two or three nodes are enough, and more for safety. [pause] The price is staleness. Thirty seconds for the rebuild, thirty in the edge, thirty in the browser. About ninety seconds. For suggestions, that is fine.

## Scene 7: The client's part (40 s)
**On screen:** clients: wait a moment after the last key (debounce); cancel the previous request.
**Narration:** Clients help too. They wait a moment after the last key press, and cancel the request that is no longer needed. The server cannot do that for them.

## Scene 8: Closing (15 s)
**Narration:** The fastest request is the one that never reaches the node. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
