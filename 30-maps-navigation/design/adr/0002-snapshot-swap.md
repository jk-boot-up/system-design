# 0002 Replace all weights at once, every few seconds

## Context
Traffic reports arrive all the time while routes are being searched. A search that reads some roads before a change and others after it can add up a path that never existed.

## Options
| Option | Costs |
|---|---|
| Change single weights in place | Searches read a mixture; a shortcut and the roads under it disagree until all are repaired |
| Read–write lock around the weights | Searches wait for {{CC_NEW}} ms at every change, or the change starves |
| Repair only the arcs above changed roads | Fast for few changes, but every report touches thousands of roads, and the bookkeeping is delicate |
| **New immutable snapshot, then one reference is swapped** | Two sets of weights in memory for a moment: about 12 MB more per set |

## Decision
`RoadsNow` gathers the reports of all regions for 250 ms, makes a new `Snapshot` (weights, shortcuts, live speeds, closed roads, a number) and publishes it with one volatile
write. A request reads the reference once and works with that snapshot to the end.

## Consequences
- Searches never wait, and never mix two moments. The test `many_threads_may_ask_while_traffic_is_replaced` proves it with four askers and a constant replacer.
- Each node makes its own snapshots. For a second or two, two nodes may answer with different traffic. The answer carries the number of its weights, which makes this visible.
- The work is the same whether one road changed or all. At one renewal in five seconds and {{CC_NEW}} ms, that is a small part of one core.

## When to choose differently
For a continent, one renewal takes seconds even on many cores. Then the arcs are customized region by region in parallel, and only regions with news are redone, up to the top separators, which are shared.
