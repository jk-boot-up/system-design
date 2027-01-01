# Classes

## The index

```mermaid
classDiagram
  class ShardIndex {
    +put(page, sequence)
    +delete(pageId, sequence)
    +refresh() bool
    +mergeOnce() bool
    +commit()
    +snapshot() Snapshot
  }
  class Snapshot { parts, sequence }
  class Part { segment, dead, priors, maxPrior }
  class Segment { +find(term) int, +cursor(term) PostingsCursor, +page(doc) PageDoc }
  class SegmentWriter { +build(pages) Segment, +merge(sources) Segment }
  class PostingsCursor { +next() int, +advance(target) int, +lookAt(target) bool, +positions(out) int }
  class MergePolicy { +pick(parts) List }
  class CommitStore { +open() Commit, +save(commit) }
  class PriorTable { +get(pageId) float }
  ShardIndex --> Snapshot : replaces
  ShardIndex --> CommitStore
  ShardIndex --> MergePolicy
  Snapshot *-- Part
  Part --> Segment
  Part ..> PriorTable
  Segment --> PostingsCursor : opens
  SegmentWriter ..> Segment : makes
```

## Searching, and the way through the network

```mermaid
classDiagram
  class RootController
  class RootService { +search(request) SearchResponse, +status() }
  class Fanout { +ask(shard, deadline, hedge, send) }
  class Replica { +cost(now), +avoid(now), +claimTrial(now), +p95() }
  class HedgeBudget { +earn(), +spend() bool }
  class LeafClient { +post(address, path, body, type) }
  class ResultMerger { +merge(found, from, size) }
  class LeafController
  class LeafService
  class ShardSearcher { +search(query, k, stats, outOfTime) SearchResult }
  RootController --> RootService
  RootService --> Fanout
  RootService --> LeafClient
  RootService ..> ResultMerger
  Fanout --> Replica
  Fanout --> HedgeBudget
  LeafClient ..> LeafController : HTTP
  LeafController --> LeafService
  LeafService --> ShardSearcher
```

Everything in `core` is plain Java without Spring: it knows neither HTTP nor a database. `Fanout` gets its clock and its timers from outside, so the tests let time stand still and move it by hand.
