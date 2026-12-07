# 1. Fan-out on write, on read, and the hybrid

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0001](../adr/0001-hybrid-fanout.md), [ADR 0004](../adr/0004-skip-inactive-users.md), `service/FeedService.java`, `cache/TimelineCache.java`, `application.yml` (`celebrity-threshold: 10000`, `timeline-size: 800`, `timeline-ttl: 30d`, `max-following: 2000`, `fanout-workers: 16`, `fanout-page-size: 1000`).
Acronyms spelled out: TTL, Lua, API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. This is the central decision of a news feed. When someone posts, who does the work, and when?

## Scene 2: Fan-out on write (90 s)
**On screen:** INPUT: author with 300 followers posts. Steps: write the post id into each follower's timeline list. RESULT: 300 small writes; reading a feed is one list read.
**Narration:** The first way is fan out on write. When someone posts, write the post identifier into the timeline of each follower. Here is the input. An author with three hundred followers. The result is three hundred small writes. After that, reading a feed is a single list read. That is very fast. Reads are the common case, so this is a good trade.

## Scene 3: Where it breaks (80 s)
**On screen:** INPUT: celebrity with 5,000,000 followers posts. RESULT: 5,000,000 writes for one post; a burst that delays everyone else.
**Narration:** Now the input is a celebrity, with five million followers. One post means five million writes, a burst that delays everything else. And most of those followers will not even open the app today.

## Scene 4: Fan-out on read (70 s)
**On screen:** INPUT: reader follows 800 accounts. RESULT: each read queries 800 authors and merges: slow, repeated for every reader.
**Narration:** The second way is fan out on read. Write nothing at post time. When a reader opens the feed, ask for the recent posts of everyone they follow, and merge. Posting is cheap. But if a reader follows eight hundred accounts, every read does eight hundred lookups, again and again.

## Scene 5: The hybrid (110 s)
**On screen:** rule: followers below 10,000 → PUSH; 10,000 or more → PULL at read time. Read = timeline from Redis + recent posts of followed celebrities, merged.
**Narration:** The design uses both. Authors with fewer than ten thousand followers are pushed into timelines. Authors with ten thousand or more are not pushed. They are pulled at read time. [pause] Why does this work? A typical reader follows many ordinary accounts, but only a few celebrities. So the pull is a handful of lookups. And a celebrity post costs one write, not five million. [pause] The threshold is a setting. When an author crosses it, nothing needs to be migrated. The rule is just applied to the next post.

## Scene 6: Skip the inactive (100 s)
**On screen:** INPUT: 1,000 followers; 200 have a built timeline in Redis (read within 30 days). RESULT: 200 pushes; 800 skipped. One Lua script per follower: "if the timeline exists, add and trim to 800".
**Narration:** One more saving. Most followers are not active. Only readers whose timeline exists in Redis receive pushes. A timeline exists if they read within thirty days. The others will build theirs when they next open the app. [pause] Here is the input. A thousand followers, two hundred with a timeline. The result is two hundred pushes. The check and the push are one Lua script, so each follower costs one round trip. Each timeline is trimmed to eight hundred entries.

## Scene 7: In process, best effort (60 s)
**On screen:** fan-out runs in the node: pages of 1,000 followers, 16 workers.
**Narration:** The pushing runs inside the node, in pages of a thousand followers, with sixteen workers. It does not use a queue. If a node crashes in the middle, some followers miss the post until their timeline is rebuilt. That is a known gap. A durable queue, like Kafka, would close it.

## Scene 8: Closing (15 s)
**Narration:** Push for the many, pull for the few. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
