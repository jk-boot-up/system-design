# High-level design

## The idea in one paragraph

Looking through every page for a word is hopeless, so the work is done beforehand: an *inverted index* lists for each word the pages that have it, sorted by page number. A search then walks a few sorted lists in step. When the pages do not fit on one
machine they are dealt out to shards; when one machine cannot answer all searches, or may fail, each shard gets copies. What remains is to keep the lists short to read, to put the best pages first, and to live with the fact that among
many machines one is always slow.

## Parts

```mermaid
flowchart TB
  subgraph online[answers in milliseconds]
    root[Root<br>parse, cache, fan out, merge]
    subgraph shard0[shard 0]
      a[Leaf 0a]
      b[Leaf 0b]
    end
    subgraph shard1[shard 1]
      c[Leaf 1a]
      d[Leaf 1b]
    end
  end
  subgraph beside[works beside the searches]
    log[(Page log)]
    builder[Builder: PageRank]
  end
  root --> a & b & c & d
  root -->|changes| log
  log --> a & b & c & d
  builder <--> log
```

| Part | Keeps | May be lost? |
|---|---|---|
| Root | a cache | yes, at any time |
| Leaf | one copy of one shard | yes, as long as its twin lives |
| Page log | all pages, links, ranks | no: backups and a standby |
| Builder | nothing | yes, run it again |

## Inside a leaf

A change goes into a buffer. Once a second the buffer becomes a **segment**: a finished small index that never changes. Because it never changes, searches read it without locks while the next one is made. Small segments are merged in the background, six of similar size
into one, so a search visits a handful and not thousands.

A page that changes is written into a new segment and marked as deleted in the old one. Both become visible in *one* step, by replacing one reference to a list of segments. A search takes that reference once at its start. That is all the concurrency control
there is, and the test with readers, writers and merges at the same time shows that it is enough.

## Inside a search

1. **Parse.** The query goes through the same analyzer as the pages. Different typings of the same question get one cache key.
2. **All words required** (the default): start with the rarest word. For each of its pages, let the other lists jump there. Skip entries, 20 bytes for each block of 128 pages, make the jumps cheap.
3. **Any word** (`mode=any`, or after nothing was found): use the limits stored with each block to leave out blocks that cannot reach the current top ten ([ADR 0005](adr/0005-block-max-pruning.md)).
4. **Score** = what the words say (BM25) + what the links say (at most 1.5 points from PageRank).
5. **Merge** at the root, hide near-copies, fetch texts for the ten that remain.

## The three difficult questions

**Why does a search ask every shard?** Because pages, not words, are dealt out. If each word lived on one machine, a search would ask only as many machines as it has words, but then whole lists of millions of pages would travel between them, and the
machine that holds "the" would melt. With pages dealt out, each shard sends twenty small rows, and load is equal by itself.

**What does it cost to wait for all?** The answer is as slow as the slowest shard. If one call in a hundred is slow, one search in a hundred is slow with one shard, and 1 − 0.99¹⁰⁰ = 63 in a hundred with a hundred shards. The root therefore never waits for one particular machine: it
picks the copy that has been fast, sends a second call when the first takes unusually long, and gives up on a shard at the deadline.

**What if two copies of a shard are not equal?** They read the same log in the same order, but refresh and merge at their own times. For about a second one may know a page that the other does not. Also, deleted pages count in the word statistics until they are merged away,
so scores may differ in the second or third digit. Reloading can thus swap two neighbours. The cache hides most of it; sending a reader always to the same copy would hide the rest and would give up the choice of the faster one. This design prefers speed.

## Alternatives that were weighed

| Question | Chosen | Record |
|---|---|---|
| Own index or a library | own, checked against Lucene | [0001](adr/0001-own-index-lucene-as-judge.md) |
| Split by page or by word | by page | [0002](adr/0002-shard-by-page.md) |
| How changes reach the copies | they read a compacted log | [0003](adr/0003-page-log-instead-of-write-ahead-log.md) |
| Change the index in place or not | immutable segments | [0004](adr/0004-immutable-segments.md) |
| How to make common words cheap | block-max pruning, no stop words | [0005](adr/0005-block-max-pruning.md) |
| Wait or leave out | one deadline, honest holes | [0006](adr/0006-deadline-and-partial-answers.md) |
| How to beat stalls | hedging with a budget | [0007](adr/0007-hedging-with-a-budget.md) |
| One program or three | one image, three roles, JSON between them | [0008](adr/0008-one-program-three-roles.md) |
| How links and words are combined | a bounded sum | [0009](adr/0009-words-plus-bounded-fame.md) |
