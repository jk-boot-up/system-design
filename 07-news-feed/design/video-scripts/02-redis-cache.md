# 2. Redis as a rebuildable cache

Length: about 5 minutes (about 650 words). Checked against: [ADR 0002](../adr/0002-redis-is-a-cache.md), `service/FeedService.java` (rebuild), `cache/TimelineCache.java`, [14 capacity](../14-capacity-and-performance.md), `application.yml` (`health.redis.enabled: false`).
Acronyms spelled out: TTL, SQL.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Redis is fast, but it can lose data. So we never let it hold anything we cannot rebuild.

## Scene 2: Derived data (70 s)
**On screen:** two columns. TRUTH: posts, follows (PostgreSQL). DERIVED: timelines (Redis). Arrow: derived is computed from truth.
**Narration:** A timeline is a list of post identifiers for one reader. It can always be computed from the follows and the posts. Because it is derived, Redis needs no replication and no persistence for the feed to be correct.

## Scene 3: The rebuild (110 s)
**On screen:** INPUT: Redis flushed. A reader asks for the feed; their timeline is missing. Steps: read the reader's follows (at most 2,000) → recent posts of the non celebrity followees → keep the newest 800 → store the list. RESULT: the same feed as before.
**Narration:** Here is the input. Redis is wiped, and a reader asks for the feed. The timeline is not there. [pause] The node rebuilds it. It reads who the reader follows, at most two thousand accounts. It fetches the recent posts of those who are not celebrities. It keeps the newest eight hundred, stores them, and returns the page. [pause] Here is the result. The same feed as before. The test checks it: the feed is identical after a full flush.

## Scene 4: Cost of a loss (60 s)
**On screen:** "a flush = a slow first read per reader, not data loss"; timeline TTL 30 days.
**Narration:** The cost of losing Redis is a slow first read for each reader, not lost data. After that, the timeline is back. Timelines also expire after thirty days of no reads, so memory is spent only on active readers.

## Scene 5: Redis down (50 s)
**On screen:** health check does not include Redis.
**Narration:** The pods do not report unready when Redis is down, on purpose. The service can still answer from the database, more slowly, which is better than removing every pod from rotation.

## Scene 6: Closing (15 s)
**Narration:** Keep the truth where it is safe, and treat the cache as a cache. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
