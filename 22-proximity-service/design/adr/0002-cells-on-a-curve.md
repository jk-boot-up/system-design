# 0002: Cells on a Hilbert curve serve the searches

Status: accepted

## Context

An ordinary index sorts by one value, and a map has two. Something must turn the map into pieces with neighbours. The index has to be right everywhere, cheap in a city with 12,000 places within 2 km *and* in
a desert with one within 10 km, and its key should be useful outside one process too: for shards, for a database, for channels.

Three indexes were written and pass the same tests. They were asked the same questions about the same 200,000 places (`./gradlew bench`; all results in [results.md](../../tests/performance/results.md)).
Counts are averages of 400 questions around the centre of the region and the same on every computer.

## Options

Places checked for each place that matches; the ideal is 1.0:

| | Geohash | Quadtree, 64 per leaf | Curve cells, at most 16 |
|---|---:|---:|---:|
| Dense city, 500 m | 3.4 | 1.7 | 1.6 |
| Dense city, 2 km | 4.0 | 1.1 | 1.6 |
| Town, 2 km | 5.0 | 1.7 | 1.7 |
| Near the pole, 2 km | 314 | 40 | 1.7 |
| One circle of 20 km at 89.9° north | 200,000 for 126 | 983 for 126 | 220 for 126 |

What they cost apart from that:

| Option | What it costs |
|---|---|
| Geohash | The cell size changes in steps of 32 in area, so the circle is often much smaller than its 9 cells. At the poles the cells become slices and the index checks everything. In return: a text in any database |
| Quadtree | Objects linked in memory: cannot be stored or divided by a key. Its shape depends on the data, so two nodes cannot talk about "cell 17". Opens 396 nodes for the 2 km circle, where the others read 4 to 6 ranges |
| **Cells on a curve, like S2** | More mathematics. Computing the cover takes tens of microseconds, whatever is in it: in the desert this index is the *slowest* of the three |
| H3, hexagons | Six neighbours at equal distance, lovely for heat maps and for smoothing demand. A hexagon cannot be divided into hexagons, so a parent does not contain its children exactly, and ranges of numbers are not exact covers. Not written here |
| PostGIS | Right, tested by thousands, and a query away. Measured in [results.md](../../tests/performance/results.md) |

## Decision

Curve cells serve (`PLACES_INDEX=cells`). The quadtree is as good or better at the search itself, and this is stated openly: if the index only had to live in the memory of one process, the quadtree would win.
The cells win because a cell is *a number*:

- as a key in a sorted list, a B-tree or any ordered store: the same search works in all of them;
- as a shard key: a shard is one range of numbers, and a dense city simply gets a shorter range;
- as a name for an area that two nodes, a log and a cache understand in the same way.

And because it has no bad place: 1.6 or 1.7 in every region, with the pole included.

`GeoBox.distanceTo` and `Cell.angleTo` measure on the globe, so no index has special code for the 180th meridian.

## Consequences

- We own 250 lines of geometry. A mistake in it loses places silently, so the tests compare with a full scan at random spots all over the globe, and check random points of 1,500 covers for gaps.
- At work, use the S2 library instead of this code. Its numbers are not the same as ours (`Cell` explains the difference), its idea is.
- The cover costs more than the search in an empty area. Nobody notices: it is still far below the time of one network round trip.
- Changing the index is a restart, because all three give the same answers.

## When to choose differently

Geohash, if the only thing you have is a key-value store with text keys. Quadtree, if everything lives in one process and density differs by factors of thousands. H3, if you count things in areas and compare an
area with its neighbours. PostGIS, if you have it already and do not need more searches than it gives.
