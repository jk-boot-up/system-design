# 0004 Segments that never change

## Context
Pages change while searches run. A packed list of page numbers cannot be changed in the middle without moving everything behind it.

## Options
| Option | Gives | Costs |
|---|---|---|
| Change lists in place | one structure, no merging | locks or complicated pages; packing gets loose; a crash leaves half a change |
| Build everything anew, every night | the best packing, the simplest code | pages are up to a day old |
| Immutable segments with merging | readers without locks, files that stay valid | each page is written several times; deleted pages take room until a merge |

## Decision
Immutable segments. The buffer becomes a segment every second; six segments of similar size become one; a segment with more than a quarter of deleted pages is rewritten alone. A snapshot, which is an unchangeable list of segments and deletion marks, is replaced in one step.

## Consequences
- A change becomes visible about a second after it was written. The median of 20 new pages was 0.89 s from sending to finding, the slowest 1.3 s.
- A search needs no lock. In the concurrent test two readers see exactly 300 pages at every moment, while 8 000 updates and all merges go on.
- A page is rewritten once for each step of six in size. From 200 pages to 20 million that is log₆(100 000) ≈ 6.4, so about seven times in its life.
- Deleted pages still count in the word statistics until they are merged away. Two copies of a shard can therefore differ slightly in their scores.

## When to choose differently
If pages never change after a night build, build one segment and leave out merging. If a number in a page changes every second, such as a stock count, keep it outside the index as the ranks are kept here.
