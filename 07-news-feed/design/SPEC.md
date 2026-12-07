# News feed: specification
| | |
|---|---|
| Status | Draft 1 |
| Scope | Posts, follows, a home feed of followed accounts' posts |
| Stack | Java 25, Spring Boot 4.2, PostgreSQL 19, Redis 8 |

## 1. Requirements
| ID | Requirement |
|---|---|
| F1 | Publish and delete a text post (≤ 1,000 characters). |
| F2 | Follow and unfollow accounts (≤ 2,000 followed). |
| F3 | Home feed: posts of followed accounts, newest first, cursor-paginated, no duplicates or gaps across pages. |
| F4 | A new follow shows the followee's recent posts at once; an unfollow removes them. |
| F5 | Profile timeline of one author. |
| N1 | Feed read p99 under 100 ms: one Redis range query + one database lookup for the page's posts. |
| N2 | Posting stays cheap for accounts with millions of followers. |
| N3 | Losing Redis loses no data: timelines rebuild from PostgreSQL. |
| N4 | Inactive users cost nothing at write time. |
| N5 | Ids are unique across nodes with no coordination and sort by time. |

## 2. The central decision: push, pull, or both
| | Fan-out on write (push) | Fan-out on read (pull) |
|---|---|---|
| Write cost | one cache write per follower | one row |
| Read cost | one cache read | one query per followee, merged |
| Good for | the 99 % of authors with few followers | accounts with millions of followers |
| Bad for | celebrities: 10 M writes per post, most for users who never come back | readers who follow many accounts |

**Hybrid (implemented).** An author with fewer than `celebrity-threshold` (10,000) followers is *pushed*: the post id is added to the cached timeline of each follower whose timeline is built. An author at or above the threshold is *pulled*: at read time the reader's followed celebrities' recent posts come from PostgreSQL (`posts_by_author` index) and are merged with the pushed ids. A user's followed-celebrity list is small (people follow few celebrities), so the pull stays cheap. A user whose timeline is not built (inactive, or Redis lost it) is skipped by fan-out and rebuilt on the next read.
Crossing the threshold needs no migration: already-pushed ids stay and merge de-duplicates by id.

## 3. Capacity (design target)
200 M users, 50 M daily active, each reads the feed 10×/day: 500 M reads/day = 5.8 k/s average, 25 k/s peak. Posts: 20 M/day = 230/s. Average followers 200 → push writes 46 k/s (fine). A single celebrity post to 20 M followers would be 20 M writes: avoided by pull. Timeline cache: 800 ids × 19 bytes + overhead ≈ 30 KB/user; for 50 M active users 1.5 TB RAM across a Redis cluster (shard by user). Post table: 20 M/day × 300 B = 6 GB/day.

## 4. Architecture
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>
**Write.** insert post (Snowflake id) → if author not a celebrity, async fan-out: followers in pages of 1,000 → Lua `if built then ZADD + trim`.
**Read.** built? else rebuild → pushed ids from `ZREVRANGEBYSCORE` below the cursor → celebrity posts from PostgreSQL below the cursor → merge, de-duplicate → load post bodies for ids not already loaded (deleted ones are absent) → page + `nextCursor` (the last id returned).
**Ids.** 41-bit ms | 10-bit node | 12-bit sequence. Sorts by time, so the cursor is just an id; JSON carries ids as strings (64-bit does not fit a JavaScript number). Redis scores are the millisecond (a 64-bit id does not fit a double), members are zero-padded ids.

## 5. Failure modes
| Failure | Behaviour |
|---|---|
| Redis lost | next read rebuilds from PostgreSQL (slower once) |
| Node dies mid fan-out | some followers miss the post in their cache until their timeline is rebuilt (open: durable fan-out queue) |
| Deleted post | skipped at hydration; never needs removal from timelines |
| Hot celebrity | pull cost bounded by the number of celebrities a user follows |
| Clock steps back | id generator waits ≤ 5 ms, otherwise refuses |
