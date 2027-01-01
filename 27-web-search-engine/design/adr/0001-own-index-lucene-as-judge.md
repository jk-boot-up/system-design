# 0001 Write the index by hand, let Lucene judge it

## Context
The task is to build a search engine, and its heart is the inverted index. Good libraries exist. Using one would be right in most companies; here the reader wants to see what is inside.

## Options
| Option | Gives | Costs |
|---|---|---|
| OpenSearch as a service | everything at once, sharding too | more than 1 GB of memory for one node, and nothing of the interesting part can be seen |
| Lucene as a library | the best open index there is | postings, skipping and merging stay a black box |
| Own index | every step can be read, changed and measured | about 1 000 lines, fewer features, and mistakes that others made and fixed long ago |

## Decision
An own index in plain Java. Lucene is on the class path of the tests only, with two jobs. As a **judge**: both get the same words, and `LuceneAgreementTest` demands the same scores to four digits. As a **yardstick**: the benchmark runs the same queries on both.

## Consequences
With 50 000 pages and one thread ([results](../../tests/performance/results.md)): any of three words takes 0.33 ms in the middle with us and 0.67 ms with Lucene, but for the slowest twentieth of the queries we need 2.1 ms and Lucene 1.6 ms. All of two words: 0.96 ms against 0.52 ms. Our index is
30.6 MB, Lucene's 21.6 MB.

The likely reasons, which we did not measure one by one: Lucene packs lengths and frequencies for vector instructions, it keeps several pairs of frequency and length for each block where we keep one, and it has had twenty years of attention. We accept the gap; the structure is the same.

## When to choose differently
Nearly always. For a product, take Lucene or a server built on it. Write an index only when its layout is your advantage, or when you want to understand it.
