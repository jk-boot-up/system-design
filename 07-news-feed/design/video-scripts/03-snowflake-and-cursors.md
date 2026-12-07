# 3. Snowflake ids and cursor pagination

Length: about 7 minutes (about 850 words). Checked against: [ADR 0003](../adr/0003-snowflake-ids.md), `core/SnowflakeId.java`, `core/Merge.java`, [09 API](../09-api-catalogue.md), [14 capacity](../14-capacity-and-performance.md). The worked id is computed from the code's bit layout.
Acronyms spelled out: UUID (universally unique identifier), SQL, API, ms (millisecond).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A feed is sorted by time, read a page at a time, while new posts keep arriving. Two small decisions make that work: how to name a post, and how to ask for the next page.

## Scene 2: Why not the usual ids (70 s)
**On screen:** AUTO-INCREMENT: needs one database to hand out numbers. UUID: unique, but random: does not sort by time.
**Narration:** An auto increment number needs one database to give out the next one. A U U I D is unique without coordination, but it is random, so it says nothing about time. We want an identifier that is unique, created anywhere, and sorts by time.

## Scene 3: The layout (120 s)
**On screen:** 64 bits: `41 bits time in ms since 2026-01-01 | 10 bits node | 12 bits sequence`. INPUT: time 1,000,000 ms after the epoch, node 3, sequence 5. RESULT: `(1,000,000 << 22) | (3 << 12) | 5` = `4,194,304,012,293`.
**Narration:** The identifier is sixty four bits. Forty one bits count milliseconds since the first of January twenty twenty six. Ten bits name the node. Twelve bits count within a millisecond. [pause] Here is the input. A post made one million milliseconds after the start, about sixteen minutes, on node three, the fifth of that millisecond. [pause] Here is the result. Shift the time up by twenty two bits, add the node shifted by twelve, and add the sequence. The identifier is four trillion, one hundred ninety four billion, three hundred four million, twelve thousand, two hundred ninety three. Larger time means a larger number, so sorting numbers sorts by time.

## Scene 4: Limits (80 s)
**On screen:** 41 bits ≈ 69.7 years; 1,024 nodes; 4,096 ids per ms per node; clock backwards ≤ 5 ms → wait; more → refuse.
**Narration:** The limits are generous. Forty one bits of milliseconds last about seventy years. Ten bits allow one thousand twenty four nodes, each with a unique number. A node can make four thousand ninety six identifiers in one millisecond. If the clock moves backwards, the generator waits, up to five milliseconds. If it is further back, it refuses. It will not hand out an identifier smaller than one it already gave. [pause] The tricky part is the node number. Each running copy needs a different one. On Kubernetes that means a stateful set number, or a small lease. That is still open.

## Scene 5: The cursor (110 s)
**On screen:** THE REQUEST: `GET /api/v1/feed?limit=20` → posts with ids …, `nextCursor: "4194304012293"`. Next: `GET /api/v1/feed?limit=20&cursor=4194304012293` → posts with id below the cursor. Contrast: page numbers `?page=2` shift when new posts arrive.
**Narration:** Pages by number have a flaw. While you read page one, new posts arrive, and page two now starts with a post you already saw. [pause] Here a page is a cursor: the identifier of the last post you saw. The next request says: give me posts older than this one. New posts at the top change nothing. And because identifiers sort by time, the database needs no timestamp index for this. The test reads twenty five posts in three pages. None missing, none repeated.

## Scene 6: Merging two lists (60 s)
**On screen:** two sorted lists of ids, one from the timeline, one from celebrity posts; merged newest first.
**Narration:** The feed is two lists, both sorted by identifier. The merge walks them together and keeps the larger one each time. It is a standard merge, and it stops as soon as the page is full.

## Scene 7: Closing (15 s)
**Narration:** An identifier that carries time, and a cursor that is an identifier. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
