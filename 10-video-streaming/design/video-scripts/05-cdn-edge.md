# 5. The CDN edge and cache hits

Length: about 6 minutes (about 780 words). Checked against: [03 deployment](../03-deployment.md), [14 capacity](../14-capacity-and-performance.md), `deploy/compose/nginx.conf`, `api/VideoController.java` (cache headers), [ADR 0002](../adr/0002-hls-segments-on-object-storage.md). The egress arithmetic is from document 14; nothing was load tested.
Acronyms spelled out: CDN, HTTP, Mbit/s and Tbit/s (said in full as megabits and terabits a second).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A million people watch the same new video. The origin cannot serve them. A cache close to the viewers can.

## Scene 2: The arithmetic (90 s)
**On screen:** INPUT: 1,000,000 viewers × 2.5 Mbit/s = 2.5 Tbit/s. With a 95 % hit ratio the origin sees the remaining 5 %: 125 Gbit/s.
**Narration:** Here is the input. One million viewers, each taking two and a half megabits a second. That is two and a half terabits a second. No set of origin servers carries that. [pause] A cache with a ninety five percent hit ratio leaves five percent for the origin. That is a hundred twenty five gigabits a second, which is still large, but is spread across a real C D N, not one site. These are calculations. They were not measured.

## Scene 3: The edge in miniature (90 s)
**On screen:** nginx edge :20080 → upstream video-1, video-2. `proxy_cache`, `proxy_cache_lock on`, header `X-Cache`.
**Narration:** The compose stack has a small edge: an nginx cache in front of the two video nodes. It stores responses. It adds a header called X Cache, that says miss or hit. A real C D N does the same job, with many sites.

## Scene 4: Miss, then hit (100 s)
**On screen:** INPUT: `GET :20080/api/v1/play/{id}/720p/seg_00000.ts` twice. RESULT: first `X-Cache: MISS` (the node serves it); second `X-Cache: HIT` (the node is not asked).
**Narration:** Here is the input. The same segment, requested twice through the edge. [pause] The first time, the edge has nothing. It asks one of the video nodes, stores the answer, and sends it. The header says miss. The second time, the edge answers by itself. The header says hit. The node is not involved. [pause] The smoke test checks exactly this.

## Scene 5: One request for a crowd (70 s)
**On screen:** `proxy_cache_lock on`: 1,000 viewers ask for an uncached segment at the same instant → 1 request to the origin.
**Narration:** A new video has a hard first moment. A thousand viewers ask for the same segment, and none is cached yet. A setting called cache lock makes the edge send one request to the origin. The others wait for it, and share the answer. Without it, the crowd would hit the origin at once.

## Scene 6: How long to keep things (80 s)
**On screen:** segments: `max-age=31536000, immutable`. Playlists: `max-age=300`. Only READY videos are served.
**Narration:** The origin tells caches how long to keep each file. Segments never change, so the answer is one year. Playlists are kept for five minutes. A video that is deleted may still play from caches until its entries expire, up to a year for segments. That is a known trade, and there is no purge call in this version.

## Scene 7: What is not here (40 s)
**On screen:** not built: purge, signed URLs, multiple regions, origin shield, load test.
**Narration:** What is not here. No purge. No signed addresses: playback is public, protected only by an unguessable random identifier. One region only. And no load test of the edge.

## Scene 8: Closing (15 s)
**Narration:** Write once, cache everywhere, and let the origin rest. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
