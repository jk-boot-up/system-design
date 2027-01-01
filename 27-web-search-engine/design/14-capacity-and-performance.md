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

{{MEASURED}}

## Where the limit is

{{LIMIT}}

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
