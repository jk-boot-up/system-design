# 0001 Route with a customizable contraction hierarchy

## Context
A route must be found in a few milliseconds in a city of 38,565 junctions, and in a country of tens of millions. The travel times change every few seconds, because
traffic is measured all the time. The method therefore has two costs that matter: one question, and one change of all weights.

## Options
Measured here on the same trips, one thread, the city of the local stack (`./gradlew routingBench`):

| Method | Junctions looked at | Mean time per route | New weights cost | What else it costs |
|---|---|---|---|---|
| Dijkstra | {{DJ_J}} | {{DJ_US}} µs | nothing | grows with the area between the ends |
| Dijkstra from both ends | {{BI_J}} | {{BI_US}} µs | nothing | about half of the above, no more |
| A* with a straight-line estimate | {{AS_J}} | {{AS_US}} µs | nothing | the estimate must assume 90 km/h everywhere, so jams make it weak |
| Classic contraction hierarchy | {{CH_J}} | {{CH_US}} µs | {{CH_BUILD}} ms, all of it again | order and shortcuts are valid for one set of weights |
| **Customizable hierarchy** | {{CC_J}} | {{CC_US}} µs | {{CC_NEW}} ms | {{CC_ARCS}} arcs in memory, more than the {{CH_SHORT}} shortcuts of the classic one |

## Decision
The customizable hierarchy. Its order of junctions comes from the shape of the map alone (nested dissection: find the few junctions whose removal cuts the city in two, put
them on top, repeat in each half). All shortcuts that any weights could need are created once. New traffic then only fills in numbers, from the
bottom up, by looking at triangles. Dijkstra, A*, the two-way search and the classic hierarchy are kept in the code: as the yardstick in tests, and for the
"Searches" view of the map page.

## Consequences
- A question costs more than with the classic hierarchy, {{CC_US}} against {{CH_US}} µs. Nobody notices either: the rest of the request takes longer.
- Weights for "tomorrow at eight" are made on demand in the same {{CC_NEW}} ms, and four such hours are kept.
- No priority queue is needed for a question. The climb simply follows parents to the root, so its longest possible work is known: {{CC_HEIGHT}} junctions per side.
- Turn costs and forbidden turns are not modelled. They need a graph whose nodes are roads instead of junctions, about three times as large; the method stays the same.
- A generated lattice city is a hard case for this method: its cuts are long ({{CC_CUT}} junctions). Real road networks have rivers, railways and villages and cut more cheaply.

## When to choose differently
With weights that never change (walking, or bicycles without traffic), the classic hierarchy is simpler to explain and faster to ask. With a graph of a few thousand
nodes, such as a warehouse, plain Dijkstra answers in well under a millisecond and nothing needs to be prepared.
