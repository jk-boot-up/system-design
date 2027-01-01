# Data flow

Two flows meet only in the leaves: pages flow in slowly through a log, and questions flow through quickly without touching the log.

## Pages: from the crawler to a searchable index

```mermaid
flowchart LR
  crawler[Crawler] -->|PUT page, crawl time| root[Root]
  root -->|next number of the shard, one transaction| log[(Page log<br>PostgreSQL)]
  log -->|changes after number n, every 200 ms| buffer[Buffer of the leaf]
  buffer -->|refresh, every second| segment[New segment<br>in memory]
  segment -->|commit, every 30 s| disk[(Segment files<br>and manifest)]
  segment -->|merge in the background| segment
```

The page log keeps only the latest state of each page together with the number of its last change. A leaf asks for "everything of my shard after number *n*", so a
copy that was away for a minute and a copy that starts empty run the same code. Nothing is sent to a leaf; it takes what it is ready for.

## Fame: from links to a number per page

```mermaid
flowchart LR
  log[(Page log)] -->|page ids and links| ranker[Builder job]
  ranker -->|PageRank, until it stands still| ranks[(page_rank and rank_run)]
  ranks -->|new version, asked every 10 s| leaf[Leaf]
  leaf -->|one small number per page,<br>beside the segments| prior[Prior table]
```

Ranks live beside the segments, not in them. A new rank for every page changes 4 bytes per page in memory and leaves the index files alone.

## Questions: from the browser to ten results

```mermaid
flowchart LR
  user[Reader] -->|query| root[Root]
  root -->|same question seen in the last 10 s| cache[(Cache of the root)]
  root -->|query, how many, time left| leaves[One copy of every shard]
  leaves -->|ids, scores, fingerprints| root
  root -->|ids of the ten winners| owners[Shards that own them]
  owners -->|title, address, snippet| root
  root -->|results, and whether they are complete| user
```

What crosses the network in the ranking phase is small: at most `(from + size) · 2` entries of five numbers per shard. Titles and texts are fetched only for the
pages that are really shown.

## What is stored where

| Data | Truth | Copies | If a copy is lost |
|---|---|---|---|
| Pages, links, change numbers | PostgreSQL | none here; a standby in production | restore the backup, let the crawler send again |
| Segments, deleted pages | derived | each leaf, on its own disk | the leaf reads the log again from zero |
| Ranks | derived | PostgreSQL, and memory of the leaves | run the job again |
| Cached answers | derived | memory of each root | nothing to do |
