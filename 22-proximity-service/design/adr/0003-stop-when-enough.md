# 0003: Sixteen cells for a circle, and stop when enough is found

Status: accepted

## Context

Two dials decide how much work a search is:

1. **How many cells may cover a circle?** Few large cells contain much that is outside. Many small ones mean many ranges to look up.
2. **How large is the circle really?** Somebody asks for "within 2 km" and gets 20 places. In the middle of Velmora 12,002 places are within 2 km. Finding 12,002 in order to return 20 is waste.

The two hard regions pull in opposite directions: a dense city wants small circles and cells, an empty desert large ones.

## Options

For the number of cells, measured for a circle of 2 km in the dense city (6,168 matches on average):

| At most | Ranges read | Places checked | Checked for each match |
|---:|---:|---:|---:|
| 6 | 3.4 | 13,430 | 2.2 |
| 8 | 3.9 | 12,753 | 2.1 |
| **16** | 5.7 | 9,887 | 1.6 |
| 32 | 9.1 | 8,395 | 1.4 |
| 64 | 13.4 | 7,530 | 1.2 |

For the size of the circle:

| Option | What it costs |
|---|---|
| One fixed cell size for the world | 1 km cells: 100 cells to open in a 5 km circle, or 3,000 places in one cell of the city |
| The circle as asked | 18,004 places checked for 20 results in the centre of the city |
| Guess the radius from the density of the region | One round instead of some; a table of densities to keep up to date, and a second round anyway when the guess is wrong |
| **Start at 100 m and double** | Up to ten rounds in an empty area |

## Decision

At most 16 cells. From 16 to 64 the work on places falls by a quarter, while the cover has four times as many cells to compute.

`nearby` starts with 100 m and doubles until 20 places are inside or the asked radius is reached. This is right, because everything inside a finished circle is known. The number of *all* matches is given only when
the caller asks with `count=true`.

## Consequences

| Question | Checked without the count | With the count |
|---|---:|---:|
| Centre of Velmora, 2 km, best 20 | 47 | 18,004 |
| Sahl Desert, 3 nearest within 50 km | 18, in 10 circles and 65 ranges | – |

- The work for a search no longer depends on how dense the city is, nor on how large a radius somebody asks for. An attacker who asks for 50 km in the city centre costs as much as everybody else, unless he asks for the
  count.
- A list that says "12,002 results" costs 380 times the work. Product people should know the price of that line.
- All circles before the last have together a third of its area, so doubling wastes little.
- A filter by category makes matches rarer, and the circle grows further: one in eight places is a café, so about 8 times as many places are checked.

## When to choose differently

If every caller needs all matches (a map that draws every dot), give them the count query and draw cells with numbers instead of dots when there are too many. If most questions come from empty areas, start at 1 km.
