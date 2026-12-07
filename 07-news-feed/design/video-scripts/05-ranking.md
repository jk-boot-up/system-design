# 5. Ranking: why it is chronological first

Length: about 5 minutes (about 650 words). Checked against: [ADR 0005](../adr/0005-chronological-first.md), [14 capacity](../14-capacity-and-performance.md), [STATUS](../../STATUS.md). Everything about ranking is a design note; none is built.
Acronyms spelled out: ML (machine learning), API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Most big feeds do not show posts newest first. They guess what you want to see. This one does not. Here is why, and what it would take.

## Scene 2: Why start newest first (80 s)
**On screen:** three reasons. PREDICTABLE: users understand it. CURSOR FRIENDLY: ids sort by time. A PRECONDITION: ranking needs candidates, and candidates come from the same merge.
**Narration:** Newest first is predictable. A user knows why a post is where it is. It works with a cursor, because the order never changes. And it is the first step of any ranked feed. A ranker needs a list of candidate posts, and the merge of timeline and celebrity posts produces exactly that.

## Scene 3: What ranking needs (100 s)
**On screen:** pipeline: candidates (merge) → score (recency, affinity, engagement) → page. Missing signals: likes, views, comments.
**Narration:** A ranked feed has three steps. Gather candidates. Score each one, using how recent it is, how close the reader is to the author, and how others reacted. Then sort by score and cut the page. [pause] Our system has the first step. It does not have the signals for the second. There are no likes, no views, and no comments. So there is nothing honest to score with.

## Scene 4: What would change (80 s)
**On screen:** cursor problem: a score changes over time → pages shift; fix: snapshot the ranked list per session.
**Narration:** Ranking would change other things. A score can change while you scroll, so page two might repeat page one. A common fix is to freeze the ranked list for a session, and page through the frozen copy. The cursor would point into that list, not into identifiers.

## Scene 5: What is not claimed (50 s)
**On screen:** "Not claimed: relevance."
**Narration:** The status says it clearly. Not claimed: relevance. This feed shows what was posted, in order. It does not try to show what you will like.

## Scene 6: Other open items (40 s)
**On screen:** durable fan-out queue; node id allocation; media; likes and comments; notifications; load test.
**Narration:** Other open items are listed. A durable fan out queue. A way to give each node a unique number. Media. Likes and comments. Notifications through the notification project. And a load test.

## Scene 7: Closing (15 s)
**Narration:** Start with an order people can understand, and add judgement only when you have the signals. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
