# Specification: a web search engine

## 1. The task

Someone types a few words and gets, within a blink, the ten pages out of very many that are most likely what they want. Pages change all day, machines fail all day, and neither may be noticeable.

This folder builds the part between a crawler and a reader: the page log, the index, the search inside a shard, the ranking, and the fan-out over shards. The index is written by hand, because in this
task the index *is* the system. Apache Lucene is used only in tests, as an independent judge of the scores and as a yardstick for speed.

## 2. What it does

| | Requirement | Where |
|---|---|---|
| F1 | Search for pages that have all words, or with `mode=any` some of them; best first | `ShardSearcher` |
| F2 | Exact phrases in quotes, excluded words, limit to one site | `QueryParser`, `ShardSearcher` |
| F3 | Order by the words of a page (BM25) and by the links to it (PageRank) | `Bm25`, `PageRank`, `PriorTable` |
| F4 | A title and a short extract with the found words marked | `SnippetMaker` |
| F5 | Notice misspelled words; use or offer the correct one | `SpellChecker`, `RootService` |
| F6 | When no page has all words, show pages with some of them, and say so | `RootService` |
| F7 | Show one of several nearly identical pages | `SimHash`, `ResultMerger` |
| F8 | Accept new, changed and deleted pages while searches run; sending twice does no harm | `PageLog`, `ShardIndex` |

Not in this folder: the crawler itself, personal results, pictures, advertisements, learning from clicks, languages without spaces between words. Section 7 says what they would change.

## 3. How well

| | Requirement | How it is checked |
|---|---|---|
| N1 | An answer after at most 400 ms, complete or not | deadline in `Fanout`; test `atTheDeadlineTheSearchGoesOnWithoutTheShard` |
| N2 | An answer with a hole says that it has one, and is never kept in the cache | container test with a stopped shard |
| N3 | The loss of any one leaf is not noticed; the loss of the database stops changes, not searches | container tests, `smoke.sh` |
| N4 | Skipping work never changes the answer | 500 random queries compared with the search that skips nothing |
| N5 | A changed page is seen exactly once at every moment, never twice, never not at all | concurrent test with two readers, a writer and merges |
| N6 | A change can be found within about a second | measured by `smoke.sh` |
| N7 | A crash at any point loses no change | commit tests; the log is read again from the last commit |
| N8 | The default stack fits in 2.2 GB of memory | limits in `compose.yaml` add up to 2016 MB |

## 4. The size to think of

The design is made for 10 billion pages and 1 billion searches a day; the arithmetic is in [14](14-capacity-and-performance.md). In short: about 500 shards of 20 million pages, each in six to seven copies, because every
search visits every shard. What runs here is the same structure with 2 shards, 2 copies and 20 000 pages.

## 5. The architecture

```mermaid
flowchart LR
  reader([Reader]) --> root[Root]
  crawler([Crawler]) --> root
  root -->|page changes| log[(Page log)]
  root -->|search| l0[Leaf 0a] & l1[Leaf 1a]
  root -.->|when 0a or 1a is slow| h0[Leaf 0b] & h1[Leaf 1b]
  log -->|each leaf reads its shard| l0 & h0 & l1 & h1
  builder[Builder] -->|links in, ranks out| log
```

- **Split by page.** Each shard holds a complete small index of its own pages. A search asks all shards; a page lives in one ([ADR 0002](adr/0002-shard-by-page.md)).
- **The log is the truth.** Leaves take changes from it in order and can always be built again ([ADR 0003](adr/0003-page-log-instead-of-write-ahead-log.md)).
- **Segments never change.** New pages make new segments, merging makes large ones out of small ones, deletions are marks ([ADR 0004](adr/0004-immutable-segments.md)).
- **Two phases.** Shards first send ids and scores; only the winners' texts are fetched afterwards.
- **One deadline.** It starts at the root, travels with each call, and is obeyed inside the search loop ([ADR 0006](adr/0006-deadline-and-partial-answers.md)).

## 6. When something breaks

| What | What the reader sees | What happens inside |
|---|---|---|
| One copy of a shard is slow | nothing | a second call after the usual time; the slow copy gets fewer calls |
| One copy is dead | nothing | the call goes to the other copy at once; after three failures the dead one is left alone, with a trial every two seconds |
| Both copies of a shard are dead | results with a note that they are incomplete | not cached, counted in a metric |
| The database is away | nothing; changes answer 503 | leaves go on from memory and disk, even after a restart |
| A leaf dies between writing files and the rename | nothing | old commit is valid, the log is read again from there |
| An index file is damaged | nothing | the checksum shows it; the leaf starts empty and is not ready until it has read the log |
| The same crawl arrives twice, or an old one late | nothing | the crawl time decides |
| Too many searches | 503 with `Retry-After` for some | 64 places in the root, 4 in each leaf |
| A root dies | the browser tries again | roots hold nothing but a cache |

## 7. What would come next

| Wish | What changes |
|---|---|
| Learning from clicks | a second ranking stage at the root for the best 200 or so, with features from the leaves; the first stage stays as it is |
| Words of links that point to a page | the text of a link belongs to the *target*, which lives on another shard: a join in the builder, then an extra field |
| Meaning instead of words | a second index of vectors for each segment, and joining two result lists |
| Japanese, Chinese, Thai | another analyzer; index and search are unchanged |
| Fresh news within a second, old pages cheaply | a small, fast tier for recent pages beside a large, slow one |
