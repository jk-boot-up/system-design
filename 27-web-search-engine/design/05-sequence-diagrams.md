# Sequences

## A search

```mermaid
sequenceDiagram
  participant U as Reader
  participant R as Root
  participant A as Leaf 0a
  participant C as Leaf 1b
  U->>R: GET /v1/search?q=lantern wick
  R->>R: words to terms, look into the cache
  par every shard
    R->>A: search, k = 20, 300 ms left
    A-->>R: 20 ids with scores, 212 found
  and
    R->>C: search, k = 20, 300 ms left
    C-->>R: 20 ids with scores, 197 found
  end
  R->>R: merge, hide copies, keep 10
  par only shards that own one of the ten
    R->>A: snippets for 6 ids
    A-->>R: titles and snippets
  and
    R->>C: snippets for 4 ids
    C-->>R: titles and snippets
  end
  R-->>U: 10 results, partial = false
```

The counts in this picture are an illustration. The whole search has 400 ms; the ranking phase may use three quarters of what is left, so that time remains for the snippets.

## A hedge overtakes a stalled copy

```mermaid
sequenceDiagram
  participant R as Root
  participant A as Leaf 0a, stalled
  participant B as Leaf 0b
  R->>A: search
  Note over R: waits as long as 95 of 100 answers<br>of the fastest copy take
  R->>B: the same search, if the budget allows
  B-->>R: answer
  R--xA: cancel
  Note over R: 0a gets at least this waiting time<br>written into its record
```

## A change becomes searchable, exactly once

```mermaid
sequenceDiagram
  participant W as Crawler
  participant R as Root
  participant P as PostgreSQL
  participant L as Leaf
  W->>R: PUT /v1/pages, crawled at t
  R->>P: BEGIN, lock the counter of the shard, number 9001
  alt t is newer than the stored crawl
    R->>P: upsert the row with number 9001, COMMIT
    R-->>W: 201 or 200, sequence 9001
  else the same or an older crawl
    R->>P: ROLLBACK, the number is given back
    R-->>W: 200, UNCHANGED
  end
  L->>P: changes after 9000
  P-->>L: 9001
  L->>L: buffer, then refresh: new segment and<br>deletion of the old page in one step
```

## A leaf comes back after a crash

```mermaid
sequenceDiagram
  participant L as Leaf
  participant D as Its disk
  participant P as PostgreSQL
  participant R as Root
  L->>D: read the manifest, check every checksum
  D-->>L: segments, log contained up to 8700
  loop until less than one batch comes back
    L->>P: changes after n, at most 500
    P-->>L: the changes
  end
  L->>L: refresh, commit, ready
  R->>L: one trial call after the pause of the circuit breaker
  L-->>R: answer, the copy gets its share again
```
