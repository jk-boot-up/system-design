# 1. A trie with top-k at every node

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0001](../adr/0001-trie-with-topk-at-nodes.md), `core/Trie.java`, `core/QueryText.java`, [14 capacity](../14-capacity-and-performance.md), tests `everyPrefixAnswersExactlyLikeABruteForceScan`, `realisticWordsRankByScoreThenLengthThenAlphabet`, `threeHundredThousandQueriesBuildAndAnswerQuickly`, `textIsNormalisedToOneSpelling`.
Acronyms spelled out: SQL, LIKE (said as written), JVM (J V M), kB.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. With every key press, the system must find the ten best completions of a prefix. Let us look at three ways, and why the third wins.

## Scene 2: Three options (110 s)
**On screen:** (a) SQL `WHERE query LIKE 'new y%' ORDER BY score DESC LIMIT 10`: a range scan and a sort for every key press. (b) Sorted array and range maximum: compact, but top ten from a range needs a heap walk. (c) Trie with the top k stored at every node: walk the prefix, read the list.
**Narration:** Option A: ask the database. A like query with a sort, for every key press. On a large table that takes milliseconds, or seconds. Too slow, and too much load. [pause] Option B: keep a sorted array, and find the best in a range. It is compact. But getting the top ten of a range needs more work each time. [pause] Option C: a trie, where every node stores the best ten completions below it. The work happens when it is built. A lookup is a walk and a read.

## Scene 3: How the lookup works (100 s)
**On screen:** INPUT: prefix `new y`. Walk: n → e → w → ␣ → y. At that node: `[new york 920.5, new york times 410.2, new yorker 300.0, …]`. RESULT: up to `limit` suggestions, best first.
**Narration:** Here is the input. The prefix, new y. The walk follows one character at a time. At the end, the node already holds its best completions, sorted by score. [pause] The result is that list, cut to the limit asked, at most ten. The work is the length of the prefix, plus ten. It does not depend on how many queries exist.

## Scene 4: Making it smaller (110 s)
**On screen:** two savings. RADIX: a chain of single-child nodes becomes one edge `york`. LISTS ONLY WHERE NEEDED: a node whose subtree has k or fewer queries stores no list. Ids are ranks, so building = merging sorted lists.
**Narration:** The trap is memory. A list at every node costs a lot. Two savings help. First, chains of nodes with one child become a single edge, holding several letters. That is a radix trie. Second, a list is stored only where the subtree holds more than ten queries. Below that, the answer is just the queries themselves. [pause] Building is cheap too. Queries are ranked once, so each node's list is a merge of its children's sorted lists.

## Scene 5: Same spelling for all (60 s)
**On screen:** `New  YORK` → `new york`. NFKC, lower case, runs of spaces become one. A query with no letter or digit, or longer than 100 characters → not usable.
**Narration:** The trie only works if one query has one spelling. So text is normalised. Unicode compatibility form, lower case, and single spaces. New, two spaces, capital York, becomes new york. Empty queries, queries with no letter or digit, and queries longer than a hundred characters are not usable.

## Scene 6: Ranking ties (40 s)
**On screen:** order: higher score first; then shorter text; then alphabetical.
**Narration:** Ties have a rule. Higher score first. Then the shorter text. Then alphabetical order. So the same data always gives the same list.

## Scene 7: Proof (70 s)
**On screen:** test: three random collections; every prefix; k = 1, 3, 10 → equals a brute-force scan. Build 300,000 queries ≈ 0.5 s; lookups well under a microsecond (the test only asserts under 50 µs).
**Narration:** How do we know it is right? A test builds three random collections. For every prefix, and for three values of k, it compares the trie with a plain scan of all queries. They are identical. [pause] A speed test builds a trie of three hundred thousand queries in about half a second on a laptop. A lookup of a short prefix takes well under a microsecond. The test itself checks only fifty microseconds, because a real request is dominated by the network.

## Scene 8: The limit and the cost (40 s)
**On screen:** matches the start of the whole query only; memory ≈ 100 bytes per node; 10 M queries ≈ 2–3 GB per node.
**Narration:** Two limits are stated. It matches the start of the whole query. A word in the middle is not found. And memory: about a hundred bytes per node. Ten million queries need two to three gigabytes on each node. Beyond that, split the trie by prefix.

## Scene 9: Closing (15 s)
**Narration:** Do the hard work once, and every key press is cheap. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
