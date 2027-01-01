# Interview guide

"Design a web search engine" is far too large for an interview. The skill that is tested is to cut out the part that matters and to go deep there. This guide does that with the parts that are built in this folder, so every claim can be tried out.

## Questions to ask at the start

| Question | Why it matters | A sensible answer |
|---|---|---|
| Is the crawler part of it? | It is a system of its own | no, pages arrive through an interface |
| How many pages, how large? | decides the number of shards | 10 billion, about 3 KB of text each |
| How many searches? | decides the number of copies | 1 billion a day |
| How fresh? | a nightly build or a living index are different designs | most within days, news within seconds |
| How quick? | the deadline shapes the fan-out | 99 % within 250 ms at the server |
| May an answer be incomplete? | the most important trade-off | rarely, and it must be noticeable |
| Personal results? | they destroy the cache | not now |

## A plan for 45 minutes

| Minutes | What |
|---|---|
| 0 to 5 | questions, and what is left out |
| 5 to 10 | the estimate: storage, shards, machines |
| 10 to 18 | the picture: root, shards with copies, page log, rank job. Follow one search and one change through it |
| 18 to 30 | inside a shard: inverted index, skipping, segments. This is what separates the answers |
| 30 to 40 | the fan-out: deadline, hedging, holes |
| 40 to 45 | what breaks, what changes at ten times the size |

## The estimate

- Text: 10¹⁰ pages × 3 KB = **30 TB**. Compressed text and index together take about as much again as the raw text, or less; take 30 TB.
- Shards: 30 TB ÷ 500 = 60 GB each, 20 million pages. That fits into the memory of one machine, and that is the point: a search must not wait for a disk.
- Searches: 10⁹ ÷ 86 400 s ≈ 11 600 a second, three times that at the peak: 35 000. With 40 % from the cache, 21 000 reach the leaves.
- Every search visits every shard: 21 000 × 500 = **10.5 million leaf searches a second**. With 10 ms of processor time each and 32 processors, a machine does 3 200. That is about 3 300 machines, or between six and seven copies of each shard.
- Changes: if each page changes every ten days, 10⁹ a day ≈ 11 600 a second, but only 23 for each shard. Writing is not the problem.

The sentence to say aloud: *"The number of pages decides how many shards I need, the number of searches decides how many copies, and because every search visits all shards their product is what costs money."*

## The core trade-off

Complete, quick, cheap: with hundreds of machines behind each search you cannot have all three at every moment. Waiting for the last shard makes the answer complete and slow. Leaving it out makes it quick and incomplete. Asking two copies of each makes it quick and
complete, and twice as expensive. The design here takes a little of each: one extra call for at most one in ten, and only when the first is late; and a hole, honestly marked, when even that does not help.

## Deep dives

**How does a search for three words work without reading three whole lists?**
Lists are sorted by page number and cut into blocks of 128. For each block a small entry holds its last page. If all words are required, the rarest list leads and the others jump: compare entries, unpack only the block that can hold the page. If any word is enough, each entry also holds the
largest frequency and the shortest page in the block, which gives a limit for the score. When all limits together do not reach the tenth best score so far, the blocks are skipped unread.

**Is the result then only approximately right?**
No. A limit is never below a true score, so a skipped page could not have won. Two details decide whether that is really true. The fame of a page belongs into the limit as well. And floating-point sums must be added in the same order everywhere; here a test failed because scores differed in the last digit when
the sorted cursors were added instead of the words in the order of the query.

**How can you change an index that is compressed and packed?**
You do not. New pages make a new small segment; a deleted page gets a mark; merging in the background joins small segments and leaves out marked pages. A page is rewritten about once for each size step, log₆ of the size. The reward is that readers need no lock and that a file, once written, stays valid.

**When exactly does a changed page become visible?**
At the refresh, once a second. The new segment and the mark on the old page are published by replacing one reference. If these were two steps, a search between them would see the page twice or not at all.

**How do the copies stay equal?**
Nobody sends them anything. They read a log in the same order and remember how far they are. A copy that was away reads on; a new copy starts at zero. The log keeps only the latest state of each page, so "from zero" means "all pages", not "all of history".

**One leaf stalls for 300 ms now and then. What do you do?**
First, know that this is normal: garbage collection, a neighbour, a disk. Then count: with 500 shards and 1 % stalls, 99.3 % of searches meet at least one. So send the call to a second copy when the first takes longer than 95 of 100 calls usually do, and take what comes first. Cap the extra calls at a
tenth, or an overload doubles itself. And take the usual time from the *fastest* copy: with two copies and one of them slow, the common 95th percentile is the slow one's time, and the cure would never start.

**Why PageRank, when anybody can count links?**
Anybody can also *create* links. A link counts as much as the page that gives it, and a page divides its weight among its links. Thousands of new pages that link to each other have hardly any weight to give.

**How do you join two scores of different kinds?**
BM25 grows with the rarity of the words; PageRank is a probability. Here the rank goes through r ÷ (r + 3) and is multiplied by 1.5. The curve rises for ordinary pages and levels off for famous ones, so fame can decide between two good pages but cannot carry a bad one to the top. The fixed maximum also keeps the pruning exact.

## Questions that follow

| Question | Answer |
|---|---|
| Why not one large database with full-text search? | For a few million pages, do exactly that. Beyond one machine you need shards, a deadline and merging of results, and then most of this design is there again |
| Why do shards count words for themselves? | Pages are dealt out by a hash, so every shard is a fair sample and its counts are nearly right. A round that adds them up costs one more wait for the slowest shard. `stats=global` does it, and the benchmark measures the difference |
| What if a whole data centre is lost? | The complete set of leaves exists in each region, built from a copy of the log. Regions do not need to agree with each other |
| How do you put page 50 of the results together? | Each shard has to send its best 500 and more. The API stops at 200, because nobody reads that far. For an export, use another interface that walks through page ids |
| How do you try a new ranking? | In a few roots, with the same leaves, for a share of readers. Compare clicks and repeated searches. Keep both formulas in the leaf and choose by a field in the call |
| Can the cache return old results? | Yes, for ten seconds. Together with a second for the refresh that is still far quicker than any crawler |
| What about a word that nobody has ever typed and every shard must look up? | It costs one binary search in each dictionary. That is the cheapest search of all |
| How do you find a bad machine? | The root knows the times of each copy. If one is regularly slower than its twin on the same shard, it is not the queries |
| Why is the dictionary in memory? | It is the one part that every search needs, and it is small. For 20 million pages it grows to tens of millions of words; then it should be a finite-state machine or a sampled table instead of an array of texts |
| How would you add "similar meaning"? | Vectors, a graph index for each segment, and joining two ranked lists. Words stay: names, numbers and rare terms are exactly where vectors are weak |

## Common mistakes

- Drawing a crawler, a queue and a "search service" and never saying how a list of pages is read.
- Dealing out *words* to machines because it sounds natural, without counting what then travels over the network.
- Calling hedging "send everything twice".
- A cache that keeps answers with holes. A disturbance of one second then lasts as long as the cache.
- Averages. The average of a leaf says nothing about a search that waits for the slowest of five hundred.
- Trusting the page text. A snippet is somebody else's HTML in your page.
- Taking change numbers from a database sequence and losing the change that committed late.
- Sending the crawled page to each copy separately. One call fails, and the copies differ for ever.
