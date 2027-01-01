# 0002 Deal out pages, not words

## Context
An index for 10 billion pages needs about 30 TB ([14](../14-capacity-and-performance.md)) and has to be split. There are two ways to cut a table of words and pages: between the pages, or between the words.

## Options
| Option | A search asks | Travels over the network | Load |
|---|---|---|---|
| By page | every shard | 20 rows from each shard | equal by itself |
| By word | one shard for each word | whole lists. "the" is in 97 of 100 pages: 9.7 billion page numbers, about 10 GB even at one byte each | the machines with common words are overrun |
| By page, in groups of old and new pages | every shard of a group | as by page | the group with news gets more |

## Decision
By page: `shard = page id modulo number of shards`, where the page id is a hash of the address. Everything about a page is on one machine, so phrases, scores and snippets need no network, and a change touches one shard.

## Consequences
- Every search visits every shard. With 500 shards, 21 000 searches a second are 10.5 million calls. This product is the largest cost of the whole system.
- The slowest shard decides, which makes [0006](0006-deadline-and-partial-answers.md) and [0007](0007-hedging-with-a-budget.md) necessary.
- Each shard counts words for itself. In the benchmark 84.6 % of the top ten stay the same as with common counts; the exchanged pages are nearly as good, for by the common counts the ten are worth 99.94 % of the best ten. `stats=global` adds the counts up first, for one more round.
- Another number of shards moves almost every page; the [runbook](../15-runbooks.md) shows how.

## When to choose differently
By word, when queries have one or two rare words and results are small, for example looking up error codes. By customer, when each search concerns one customer only: then one shard is enough for each search.
