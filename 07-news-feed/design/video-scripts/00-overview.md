# 0. The news feed: posts, follows, timelines

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), `application.yml`, `tests/e2e/smoke.sh`.
Acronyms spelled out: API, ID (I D), HTTP, TTL (time to live), SQL.

## Scene 1: Opening (20 s)
**On screen:** title; a scrolling list of posts.
**Narration:** This video is presented by Jayasekhar Konduru. A news feed looks like one list. Behind it, the system must merge the posts of hundreds of people you follow, in order, fast, for millions of readers. Let us see the design in one pass.

## Scene 2: Three actions (80 s)
**On screen:** THE REQUESTS: `POST /api/v1/posts {"body":"hello"}` → `201 {id, author, createdAt}`; `POST /api/v1/follows {"followee":"u-7"}` → `204`; `GET /api/v1/feed?limit=20` → `{posts[], nextCursor}`.
**Narration:** There are three actions. Post something. Follow someone. And read the feed. Here are the requests, and the results. A post returns its identifier. A follow returns no content. A feed read returns up to a hundred posts, newest first, and a cursor for the next page.

## Scene 3: Two stores (80 s)
**On screen:** system diagram: feed-1 :19781, feed-2 :19782; PostgreSQL :19732 (posts, follows) = truth; Redis :19779 (timelines) = cache.
**Narration:** PostgreSQL holds the truth: every post and every follow. Redis holds timelines, one list of post identifiers for each active reader. A timeline is derived data. If Redis is wiped, the feed is rebuilt from the database, and a reader only notices a slower first read. The service itself keeps no state, so any node can serve any request.

## Scene 4: The hard question (90 s)
**On screen:** two bars. PUSH: one post written into 5,000,000 timelines. PULL: one read queries 800 followees.
**Narration:** The hard question is when to do the work. Do it at post time, and a post by a famous person must be written into millions of timelines. Do it at read time, and every read must query everyone you follow. Neither is good for all authors. The design uses both, depending on the author. That is the next video.

## Scene 5: A page of the feed (80 s)
**On screen:** INPUT: `GET /api/v1/feed?limit=20`. Steps: read the reader's timeline from Redis → fetch recent posts of followed celebrities → merge newest first → cut at the limit. RESULT: 20 posts and `nextCursor`.
**Narration:** Here is the input. A read of twenty posts. The node reads this reader's timeline from Redis. It also fetches the recent posts of followed celebrities, who are not in the timeline. It merges the two lists by identifier, newest first, and cuts at twenty. [pause] Here is the result. Twenty posts, and a cursor that is the identifier of the last one.

## Scene 6: The tests (60 s)
**On screen:** results: 25 posts paged in 3 pages, no gap or duplicate; feed identical after `FLUSHALL`; 160,000 ids from 8 threads, no collision. Smoke test passes on the compose stack.
**Narration:** The tests check the things that go wrong. Twenty five posts, read in three pages, with none missing and none repeated. The feed after Redis is wiped, the same as before. A hundred sixty thousand identifiers from eight threads, all different. And an end to end test passes on the compose stack.

## Scene 7: What is honest (50 s)
**On screen:** open list: ranking, durable fan-out queue, node id allocation, media, likes and comments, load test.
**Narration:** Three things to say plainly. The feed is newest first. There is no ranking. Pushing posts runs inside the node, and is best effort. If a node crashes in the middle, some timelines miss a post until they are rebuilt. A durable queue would close that gap. And no load test has been run.

## Scene 8: Closing (15 s)
**Narration:** Truth in the database, speed in the cache, and two paths for two kinds of author. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
