# 0004 Vector tiles: near views on demand, far views at start, traffic apart

## Context
The map is drawn from squares at seven zoom levels. Someone has to turn the roads into those squares: before anybody asks, or when they ask. And the
map lives for months while the traffic on it lives for seconds.

## Options
| Option | Costs |
|---|---|
| Pictures (PNG) made in advance | Simple clients; about ten times the bytes, blurred between zoom levels, a new set for every style and language |
| All vector tiles in advance | {{T_ALL}} tiles and {{T_KB}} KB for this city, seconds of work; for the planet hundreds of millions, most never looked at |
| All vector tiles on demand | The first visitor of a far view waits for the whole city to be simplified |
| **Far views at start, near views on demand with a cache** | Two paths through one builder; the first visitor of a quiet street waits {{T16_MS}} ms |
| Traffic inside the base tiles | Every tile changes every five seconds; no cache anywhere is of use |

## Decision
Zoom 10 to 13 is built when the node starts. Zoom 14 to 16 is built when asked for and kept in a cache limited by bytes. When many ask for the same missing tile, one builds it. The address of a tile
contains the edition of the map, so it may be cached for ever. Traffic is a second, small layer with a life of five seconds.

## Consequences
- A new map needs no cache to be emptied: the page learns the new edition and asks for other addresses.
- With a delivery network in front, a node sees each tile about once per edition. The local load test asks the nodes directly and so shows the worst case.
- The page draws the tiles itself, so style, language and night colours are the client's choice.

## When to choose differently
For a map that is printed or shown in clients without a drawing surface, pictures are right. For the planet, build in advance up to about zoom 12 in a batch job and store the files in an
object store; keep on-demand building for the rest.
