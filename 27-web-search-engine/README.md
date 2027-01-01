# Web search engine

Type a few words, get the ten best of many pages in a few milliseconds, while pages change and machines fail. Everything between the crawler and the reader is built here: a hand-written inverted index with packed postings and skip entries, immutable
segments with merging, BM25 with block-max pruning, phrases, PageRank, spelling correction, snippets, and a fan-out over shards with a deadline and hedged calls. Apache Lucene judges the scores in the tests.

**[Watch the animated walkthrough](design/walkthrough/index.html)** · [Specification](design/SPEC.md) · [Design documents](design/README.md) · [Decisions](design/adr/README.md) · [Interview guide](design/16-interview-guide.md) · [Status](STATUS.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="design/diagrams/web-search-engine--web-search-engine.dark.svg">
  <img alt="Web search engine diagram" src="design/diagrams/web-search-engine--web-search-engine.light.svg">
</picture>

## Run it

Docker, a JDK 25 and python3 are enough; see [prerequisites](PREREQUISITES.md).

```bash
./run.sh up        # builds, generates 20 000 pages, starts 2 shards x 2 copies: http://localhost:21700
./run.sh demo      # the story in the terminal
./run.sh smoke     # a whole journey, with stopped machines
./run.sh test      # unit tests, then tests with PostgreSQL in a container
./run.sh load      # about a minute of load
./run.sh bench     # the index next to Lucene, no containers
./run.sh down      # stops and removes everything
```

Try `lantern wick`, `"lantern wick"`, `telescpoe`, `bridge -violin`, `site:lantern-guide.test glass`.

## What you can learn here

| Question | Short answer | More |
|---|---|---|
| How can a list of millions of pages be read in microseconds? | It is not read: blocks are skipped with the help of 20-byte entries | [Data design](design/04-database-design.md), [ADR 0005](design/adr/0005-block-max-pruning.md) |
| How does an index change while it is read? | It does not; new segments replace old ones in one step | [ADR 0004](design/adr/0004-immutable-segments.md) |
| Why is one slow machine everybody's problem? | Every search waits for all shards | [ADR 0007](design/adr/0007-hedging-with-a-budget.md) |
| What if a shard is missing? | The answer says so | [ADR 0006](design/adr/0006-deadline-and-partial-answers.md) |
| How do copies stay equal? | They read the same log | [ADR 0003](design/adr/0003-page-log-instead-of-write-ahead-log.md) |
| Why not simply Lucene? | In a product: yes, Lucene | [ADR 0001](design/adr/0001-own-index-lucene-as-judge.md) |

## Measured on this computer

| | Result |
|---|---|
| Searches a second without the cache, nothing refused | 400 |
| Time at 400 a second | 2.1 ms at the median, 127 ms for 95 of 100 |
| 1 leaf call in 20 stalls for 150 ms | 95 of 100 searches within 155 ms without a second call, within 36 ms with one |
| Any of three words in 50,000 pages, one thread | 0.30 ms and 93 pages scored, instead of 1.68 ms and 43,301; Lucene 0.41 ms |
| A new page can be found | after 0.9 s at the median |

Details and commands: [results](tests/performance/results.md).

## What runs on this computer and what does not

| | Here | Full size | Why not here |
|---|---|---|---|
| Pages | 20 000 generated ones in the stack, 50 000 in the benchmark | 10 billion | the index alone would be about 30 TB |
| Shards and copies | 2 × 2 leaves with one processor each | 500 × 6 to 7 | 3 300 machines; here each leaf has 288 MB |
| The effect of many shards on stalls | shown with an artificial stall in 1 of 20 calls | natural stalls in 1 of 100 calls on 500 shards | with two shards natural stalls are too rare to be seen; the switch `SEARCH_FAULTS` makes them |
| Regions | one | a full set of leaves in each | one computer is one place; what changes is written in the [interview guide](design/16-interview-guide.md) |
| Kubernetes | the files are complete and are rendered by a check | a cluster | the cluster itself does not fit beside the stack in 4 GB |
| Real web pages | none: invented by a generator with a fixed seed | a crawler | texts of other people do not belong into this repository |
| Ranking quality | the order can be explained, and is compared with Lucene | judged queries and clicks | nobody has judged results for an invented web |

## Folders

```
services/search-service/    the program: core (plain Java), leaf, root, builder, store
deploy/compose, deploy/k8s   local stack; Kubernetes base with overlays dev and prod
tests/e2e                    smoke.sh and demo.sh
tests/performance            LoadTest.java, results.md
design/                      documents, decision records, diagrams, walkthrough
```
