# Capacity and performance

Two kinds of numbers are kept apart here: arithmetic for the large design, shown in full, and measurements from this computer, with the command that made them.

## From readers to machines

**Assumptions.** 10 billion pages of about 3 KB text; 1 billion searches a day; a peak of three times the average; 40 % answered from the cache; every page changes once in ten days.

| Question | Calculation | Result |
|---|---|---|
| Searches, average | 10⁹ ÷ 86 400 s | 11 600 a second |
| Searches, peak | 11 600 × 3 | 35 000 a second |
| Searches that reach the leaves | 35 000 × 0.6 | 21 000 a second |
| Raw text | 10¹⁰ × 3 KB | 30 TB |
| Index with compressed text | about the size of the text, see below | 30 TB |
| Pages in a shard | chosen so that a shard fits into the memory of one machine | 20 million, 60 GB |
| Shards | 10¹⁰ ÷ 2 × 10⁷ | 500 |
| Leaf searches | 21 000 × 500 | 10.5 million a second |
| Leaf searches one machine can do | 32 processors ÷ 10 ms (assumed for 20 million pages) | 3 200 a second |
| Leaf machines | 10.5 million ÷ 3 200 | 3 300, so 6.6 copies of each shard |
| Changes | 10¹⁰ ÷ 10 days ÷ 86 400 s | 11 600 a second, 23 for each shard |
| Rows from leaves to the root | 21 000 × 500 × 20 rows × 100 B | 21 GB a second in JSON |
| Memory for a PageRank round | 10¹⁰ pages × 2 numbers × 8 B | 160 GB, without the links: not for one small machine |

Three things follow. The product of searches and shards is what costs money, so a quicker leaf and a better cache are worth more than anything else. Writing is easy. And the root cannot talk to 500 leaves in JSON.

**How many searches meet a slow shard?** If one leaf call in a hundred stalls: with 2 shards 1 − 0.99² = 2 %, with 100 shards 63 %, with 500 shards 99.3 %. What is a rare event for a machine is the normal state of the system.

## Measured here

Everything ran on one laptop with four processors for Docker; the [results](../tests/performance/results.md) have the commands and the conditions. The answers come from 20,000 pages on two shards with two copies each, without the cache unless it says so.

| | Searches a second | p50 | p95 | p99 | Slowest | Refused | Answers with holes |
|---|---:|---:|---:|---:|---:|---:|---:|
| Normal | 100 | 3.6 ms | 53 ms | 106 ms | 150 ms | 0 | 0 |
| 1 leaf call in 20 stalls for 150 ms, no second call | 100 | 3.7 ms | 155 ms | 178 ms | 248 ms | 0 | 0 |
| The same, with a second call | 100 | 3.9 ms | 36 ms | 128 ms | 265 ms | 0 | 0 |
| Twice as many | 200 | 2.5 ms | 104 ms | 466 ms | 675 ms | 0 | 0 |
| Four times as many | 400 | 2.1 ms | 127 ms | 221 ms | 396 ms | 0 | 0 |
| Eight times as many | 800 | 53 ms | 566 ms | 1,141 ms | 1,616 ms | 3,758 of 16,000 | 206 |
| With the cache, 59 % from it | 400 | 1.7 ms | 115 ms | 300 ms | 567 ms | 69 of 8,000, all in the first second | 47 |

And the index alone, next to Lucene:

| 50,000 pages, one thread, microseconds | p50 | p95 | p99 | Pages scored |
|---|---:|---:|---:|---:|
| Any of 3 words, every page | 1,680 | 2,076 | 2,190 | 43,301 |
| Any of 3 words, blocks skipped | 296 | 3,018 | 3,563 | 93 |
| Any of 3 words with link value, every page | 1,855 | 2,288 | 2,402 | 43,301 |
| Any of 3 words with link value, blocks skipped | 233 | 1,479 | 1,655 | 39 |
| Any of 3 words, Lucene | 412 | 1,048 | 1,525 | |
| All of 2 words | 810 | 1,698 | 1,705 | 17,633 |
| All of 2 words, Lucene | 386 | 904 | 1,351 | |
| Phrase of 2 words | 3,506 | 10,285 | 11,198 | 11,772 |
| Spelling, a word with two mistakes | 407 | 553 | 553 | |

- **Skipping pays in the middle and can cost at the edge.** The median search is six to eight times faster and scores 93 pages instead of 43,301. But the slowest searches with words alone take longer than without skipping: when all pages score about the same, nothing can be skipped, and the bookkeeping is wasted. With link values the best pages stand out, and the slow end becomes shorter as well.
- **Lucene is better at the edge and for searches with all words**, about twice as fast, and its index is 30 % smaller. This is the price of an index that can be read in an afternoon.
- **A shard may count for itself.** With word counts of their own, two shards find 84.6 % of the same ten pages, and what they find is worth 99.94 % of the best ten.
- Building takes 2.6 s for 50,000 pages, 19,000 a second. The median of 20 new pages was 0.89 s from sending to finding, the slowest 1.3 s.

## Where the limit is

**The root is full first.** At 400 searches a second nothing was refused. At 800 a quarter was, at once and with `Retry-After`, while the others were answered. Over the whole run the root used 130 s of processor time and each leaf 67 s: it reads the JSON of every leaf, twice for each search, once for the ranking and once for the texts.
So the next machine here would be a second root, which needs no agreement with anybody. With more pages the order changes: the work of a root stays the same, the work of a leaf grows.

**Pauses make the slow end.** The median is 2 to 4 ms, and the 99th percentile thirty to a hundred times that. On this computer seven Java programs, PostgreSQL and the load program share four processors, and the collector of garbage in the root stops it for 40 ms on average and sometimes for 150. Two things had to be changed because of it:

- The root had a heap of 128 MB, in which short-lived objects reached the old generation. Every five seconds a full collection stopped it for up to 448 ms. With larger survivor spaces and 224 MB there was none any more.
- A search that found all 64 places taken was refused at once. During a pause of 150 ms at 400 searches a second, 60 searches arrive together, so some were refused although the next moment was idle. Now a search waits for a place for up to a quarter of its deadline. The refusals at 200 and 400 searches a second went from 147 to 0.

## Ten times and a hundred times as much

| | Ten times the searches | Ten times the pages | A hundred times both |
|---|---|---|---|
| Leaves | ten times the copies | ten times the shards | both, so 10 000 times the leaf calls: not affordable in this form |
| Root | more roots; they hold nothing | a level between: 20 roots that each ask 25 leaves and merge | three levels |
| Messages | JSON to binary, 100 B to 28 B for a row | the same | the same |
| Cache | shared between roots, or the same query always to the same root; the share of hits rises | unchanged | results of popular queries computed in advance |
| Which shards are asked | all | a small tier with the best tenth of the pages first; the others only when it finds too little | the same, with more tiers |
| Page log | unchanged | one database for each group of shards, or Kafka | Kafka |
| PageRank | unchanged | links split over machines, rounds as a batch job | only changed parts are computed again |

The step that matters most is the tier in the seventh row. Asking every page for every question is honest, simple and, at some size, wasteful: most answers come from the few pages that people trust.
