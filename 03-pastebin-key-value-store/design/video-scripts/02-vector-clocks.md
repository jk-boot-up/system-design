# 2. Vector clocks and conflicts

Length: about 6 minutes (about 780 words). Checked against: [ADR 0002](../adr/0002-vector-clocks.md), `core/VectorClock.java`, `core/Versioned.java`, [09 API](../09-api-catalogue.md) (`context`, `conflict`), the failure-injection tests.
Acronyms spelled out: LWW (last write wins), API.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Two people write to the same key at the same time, on different nodes. Which write wins? The honest answer may be: neither. Let us see how the store knows.

## Scene 2: Why timestamps lie (80 s)
**On screen:** INPUT: write A at 12:00:00.005 on node 1 (clock 5 ms fast); write B at 12:00:00.002 on node 2, made after seeing A. RESULT: last write wins keeps A, loses B.
**Narration:** The simple rule is last write wins, using timestamps. But clocks on two machines differ by a few milliseconds. A write made after seeing another can still carry an earlier time. Then the newer write is thrown away, silently. And truly concurrent writes lose one of the two, with no warning.

## Scene 3: A vector clock (110 s)
**On screen:** INPUT: three writes. W1 on node A: `{A:1}`. W2 made from W1 on node A: `{A:2}`. W3 made from W1 on node B: `{A:1, B:1}`. RESULT: W2 vs W3: neither dominates, concurrent; W1 vs W2: W2 dominates.
**Narration:** A vector clock is a small table of counters, one for each coordinating node. Here is the input. The first write, on node A, has A one. A second write is made from the first, on node A again. Its clock is A two. A third write is made from the first too, but on node B. Its clock is A one, B one. [pause] Here is the result. The second clock is above the first in every counter, so it replaces it. But the second and third have no order. A has two against one, and B has zero against one. They are concurrent, and both must be kept.

## Scene 4: Siblings and the context (90 s)
**On screen:** THE REQUEST: `GET /api/v1/kv/{key}`. THE RESULT: `{"versions":[{value…},{value…}],"context":"…","conflict":true}`. Then `PUT` with the returned `context`.
**Narration:** When the store holds two concurrent versions, a read returns both, called siblings, with the flag conflict set to true. It also returns a context. The client merges the values, and writes back, passing the context. The new clock dominates both, so the conflict is gone.

## Scene 5: Why the pastebin does not care (50 s)
**On screen:** pastes are write once; rule "take the newest sibling".
**Narration:** A paste is written once, with a random id. Two writers to the same id essentially do not happen. So the paste service takes the newest version if it ever sees two. A shopping cart would need a real merge. A paste does not.

## Scene 6: The cost (50 s)
**On screen:** clock size bounded by the number of nodes.
**Narration:** There is a cost. The clock grows with the number of nodes that coordinate writes. In a small cluster, that is bounded. And the client must be able to handle siblings.

## Scene 7: Closing (15 s)
**Narration:** Detect concurrency exactly, and let the client decide. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
