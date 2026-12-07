# 1. Geohash cells and neighbour search

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0001](../adr/0001-geohash-grid.md), `geo/Geohash.java`, `geo/GeoIndex.java` (precision 6), `geo/GeoMath.java`, [14 capacity](../14-capacity-and-performance.md). The geohash values were computed with the code's algorithm.
Acronyms spelled out: GPS, API, H3 (Uber's hexagonal grid), S2 (Google's spherical cells).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Ten thousand drivers. One rider. Which drivers are within five kilometres? The answer must not depend on how many drivers there are.

## Scene 2: Names for places (100 s)
**On screen:** INPUT: Oslo, latitude 59.9139, longitude 10.7522. Process: halve the world: longitude first, then latitude, alternating; 5 bits per character in base 32. RESULT: precision 4: `u4xs`; 5: `u4xsu`; 6: `u4xsud`. Rule: longer = smaller cell; shared prefix = nearby.
**Narration:** A geohash gives a place a name. Here is the input. The coordinates of Oslo. [pause] Split the world in half by longitude, and note which half. Then split by latitude. Keep alternating. Every split is one bit, and every five bits become one character. [pause] Here is the result. Four characters, u four x s. Five, u four x s u. Six, u four x s u d. A longer name means a smaller area, and all names that start the same are inside the same bigger area.

## Scene 3: The cell size we use (60 s)
**On screen:** precision 6: about 1.2 km × 0.6 km; "a good fit for a 1 to 5 km pickup search".
**Narration:** The service uses six characters. A cell is about one point two kilometres by six hundred metres. That is a good size for a search of one to five kilometres. Each driver is filed in a set named by their cell.

## Scene 4: Neighbours (110 s)
**On screen:** INPUT: rider at the edge of cell `u4xsud`; a driver 100 m away is in the next cell. RESULT: searching only the rider's cell misses the driver; the query reads a block of cells around, sized from the radius and the real cell width at this latitude (at most 12 rings).
**Narration:** Here is the input. A rider stands at the edge of a cell. A driver one hundred metres away is in the next cell. If we looked only at the rider's cell, we would miss them. [pause] So a query reads a block of cells around the rider. How many? It depends on the radius, and on the real size of a cell. Cells get narrower towards the poles, so the block is calculated for the latitude. At most twelve rings are read. [pause] Here is the result. Every driver within the radius is in one of those cells. Then exact distances are computed, and the ones outside the radius are dropped.

## Scene 5: The date line (80 s)
**On screen:** INPUT: Fiji, two points about 1 km apart across the date line, latitude 17.7134 south: longitude 179.995 east → `ruzgpz`; longitude 179.995 west → `2hb50p`. RESULT: unrelated names; the neighbour logic wraps longitude.
**Narration:** The edges of the map are the hard cases. Here is the input. Two points in Fiji, on either side of the date line, about one kilometre apart. One is at longitude one seventy nine point nine nine five east, the other at the same distance west. They are close, but their names are unrelated: r u z g p z, and two h b five zero p. [pause] The neighbour logic wraps around the map, so a search near the date line finds drivers on the other side. A similar care is taken at the poles.

## Scene 6: Proved against brute force (70 s)
**On screen:** test: for 180 queries in 3 regions (including Oslo and Fiji), the cell search result equals the scan of every driver.
**Narration:** How do we know it is right? A test compares it with the slow method. It places drivers around three regions, including Oslo and Fiji, and runs one hundred eighty queries. For each, the cell search must return exactly what a scan of every driver returns. It passes.

## Scene 7: Why not something better (70 s)
**On screen:** ADR 0001: geohash cells are rectangles; neighbours not equidistant. Better in production: H3 hexagons, S2. Redis `GEOSEARCH` puts all drivers in one key.
**Narration:** Geohash has weaknesses. Cells are rectangles, and their neighbours are not all at the same distance. Production systems use hexagons, like H three, or spherical cells, like S two. The code isolates the index behind a small interface, so changing it touches only that part. [pause] Redis also has a built in geographic search. It keeps all drivers in one key, which lives on one shard. Cells spread across keys. And they show the mechanism clearly.

## Scene 8: Closing (15 s)
**Narration:** Name the place, read the cell and its neighbours, and check the distance. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
