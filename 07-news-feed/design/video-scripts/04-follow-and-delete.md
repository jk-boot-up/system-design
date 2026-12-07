# 4. Follow, unfollow and delete

Length: about 5 minutes (about 650 words). Checked against: [09 API](../09-api-catalogue.md), [04 database](../04-database-design.md), [05 sequence](../05-sequence-diagrams.md), `service/FeedService.java`, `application.yml` (`max-following: 2000`).
Acronyms spelled out: API, SQL.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. The feed must change when the social graph changes. When you follow someone, their posts should appear. When you unfollow, they should vanish.

## Scene 2: Follow (100 s)
**On screen:** THE REQUEST: `POST /api/v1/follows {"followee":"u-7"}`. THE RESULT: `204`. Steps in one transaction: insert follow; update follower and following counters. Then: backfill u-7's recent posts into this reader's timeline, if it exists.
**Narration:** Here is the request. Follow user seven. Following yourself gives four hundred. Following more than two thousand accounts gives four zero nine. [pause] The follow and both counters change in one transaction. The counters matter: the follower count decides whether an author is treated as a celebrity. [pause] Then comes the backfill. If the reader's timeline exists, and the new followee is not a celebrity, their recent posts are added, so the feed shows them at once. A celebrity's posts are pulled at read time anyway.

## Scene 3: Unfollow (60 s)
**On screen:** `DELETE /api/v1/follows/u-7` → `204`; remove u-7's posts from the reader's timeline.
**Narration:** Unfollow reverses it. The follow row and the counters change. Then that author's recent posts are removed from the reader's timeline. The next read shows no more of them.

## Scene 4: Deleting a post (70 s)
**On screen:** `DELETE /api/v1/posts/{id}` → `204`; timelines drop it lazily when a page is built; another user's post → `404`.
**Narration:** Deleting a post removes it from the database. The timelines that hold its identifier are not rewritten. When a page is built, the identifiers are looked up, and a deleted post simply comes back missing and is skipped. Only the author can delete. Anyone else gets four zero four, the same as a post that does not exist, so a stranger learns nothing.

## Scene 5: Crossing the threshold (50 s)
**On screen:** author goes from 9,999 to 10,000 followers: "no migration".
**Narration:** What happens when an author becomes a celebrity? Nothing special. Their old posts are already in the timelines. New posts are no longer pushed, and are pulled instead. No migration is needed.

## Scene 6: The tests (40 s)
**On screen:** tests: follow, unfollow, delete, cap, access control.
**Narration:** The integration tests cover follow and unfollow, delete, the timeline cap, and access control. They run against real PostgreSQL and Redis.

## Scene 7: Closing (15 s)
**Narration:** A change to the graph is a change to the timeline. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
