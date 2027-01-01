# System, modules, services

## In its surroundings

```mermaid
flowchart LR
  reader((Reader)) --> edge[Edge: TLS, limits per address] --> search[Web search engine]
  crawler[Crawler] -->|pages, links| search
  operator((Operator)) -->|status, metrics| search
```

The crawler is not part of this system. Here its place is taken by a generator that invents 20 000 pages with a fixed seed.

## Services

```mermaid
flowchart TB
  root[Root<br>parses, fans out, merges, caches<br>holds nothing that matters]
  leaf[Leaf<br>one copy of one shard<br>answers and follows the log]
  builder[Builder<br>fills the log, computes ranks<br>ends]
  log[(Page log)]
  root -->|HTTP, JSON| leaf
  root --> log
  leaf --> log
  builder --> log
```

## Packages of `search-service`

```mermaid
flowchart TB
  root[root] --> wire[wire] & query & store
  leaf[leaf] --> wire & query & snippet & spell & store
  builder[builder] --> corpus & rank & store
  store[store] --> index
  query[core.query] --> index
  spell[core.spell] --> index
  snippet[core.snippet] --> text
  index[core.index] --> text[core.text]
  corpus[core.corpus]
  rank[core.rank]
```

Arrows point only downwards. `core` can be taken out and used in a program without Spring, which is what the benchmark does.

| Package | Its one job |
|---|---|
| `core.text` | text to terms, fingerprints |
| `core.index` | segments, merging, commits |
| `core.query` | parsing, BM25, pruned and strict search |
| `core.rank`, `core.spell`, `core.snippet` | PageRank, close words, the lines below a title |
| `store` | everything that is SQL |
| `leaf`, `root`, `builder` | the three roles |
