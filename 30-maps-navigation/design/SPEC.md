# Specification

A navigation service for one city: a map that can be moved and zoomed, the fastest route for the traffic of this minute, an arrival time that can be trusted, and live traffic that is learned from
the phones of the drivers. The city is invented: junctions, streets and names are drawn by the program from a fixed seed. No outside map data is used.

## What it must do

| Requirement | How it shows |
|---|---|
| Show the map from the whole city down to single streets | Seven zoom levels, 10 to 16, as vector tiles |
| Find the fastest route between any two points, with up to three alternatives | `GET /api/v1/routes`; alternatives share at most 70 % of the way with a route that is already shown and take at most 30 % longer |
| Say when one arrives, with a range | Seconds, earliest and latest; the range holds for about 80 % of simulated rush-hour trips |
| Plan a later departure | `departAt`: usual speeds of that hour of the week |
| Take positions of vehicles and learn the speed of roads | A jam on a road with enough witnesses changes routes in well under two minutes |
| Obey closed roads | An operator closes a bridge; within seconds no route uses it |
| Find places and streets by name | Beginning of any word |
| Compare the search methods | Five methods on one trip, with the junctions that each looked at |

## What it need not do

Turn costs and forbidden turns, public transport, walking, house numbers, saved places, spoken guidance and offline maps are left out. A trip is not kept on the server: the phone knows its route, notices when it has left
it, and asks again. Edits of the map happen by a new edition.

## Qualities

| Quality | Target | Why this number |
|---|---|---|
| Route, answered by the server | 95 % within 50 ms, 99 % within 150 ms | A tap must feel immediate, and the mobile network already takes 50 to 100 ms |
| Tile | 95 % within 30 ms from the node | A screen needs 12 to 20 tiles, asked for together |
| Age of traffic in routes | Under 15 s after an observation is counted; under 90 s from the first slow car | Drivers forgive a minute, not ten |
| Mean error of the arrival time | Under 10 % | Below the noise of parking and traffic lights |
| Availability of routes | 99.95 % | 22 minutes a month; traffic may fail more often, because routes do not depend on it |
| Privacy | No name of a vehicle in the log, positions gone after one hour, no start or end of a trip in the database | Positions are the most telling data that exist |

## Architecture

```mermaid
flowchart LR
  P[Phone or map page] -->|routes, tiles, names| N[navigation nodes]
  P -->|positions| T[traffic nodes]
  T -->|gps-positions| K[(Kafka)]
  K -->|by vehicle| M[matcher]
  M -->|road-observations| K
  K -->|by region| A[aggregator]
  A -->|region-speeds, compacted| K
  K -->|newest per region| N
  O[Operator] -->|closures| T
  T --> D[(PostgreSQL)]
  D -->|usual speeds, closures| N
```

Matcher and aggregator are two workers inside the traffic role. All roles are one program (`services/maps-service`), started with another value of `MAPS_ROLE`. The third role, `fleet`,
exists only here: it pretends to be the drivers and holds the "real world" that the navigation may not look at.

## How a route is found

1. Both points are put on the nearest open road. A point in the middle of a two-way street may be left towards either end, so a search starts with up to two junctions and their times.
2. The node takes the current snapshot of weights: one reference, read once.
3. Two climbs start, from the beginning and from the end. Each only goes to more important junctions. Where they meet, a way is found; the best meeting wins.
4. Shortcuts on that way are taken apart until only roads are left.
5. The arrival model drives the route in thought and prices each road at the hour it is reached.
6. Directions name a street once, not at each junction.

## How traffic becomes weights

A phone sends a position every two seconds. The matcher finds the roads of a series of nine and writes "this vehicle covered 41 metres of road 5,120 in 6 seconds". The aggregator adds metres and seconds
per road and half minute, for five minutes, newer ones counting more. Every five seconds it publishes the speeds of its regions. A road needs two different vehicles before anything is said about it. Each navigation node
mixes these speeds with the usual ones, more vehicles giving more trust and age taking it away, and makes a new snapshot.

## Rules that always hold

- Every fast search returns the same travel time as Dijkstra, for any weights, with closed roads. Tests compare 1,200 random trips across four sets of weights for each method.
- A route is an unbroken chain of roads in their driving direction, and its length equals the length of the line that is drawn.
- The speeds of a region depend on the set of observations, not on their order or repetition.
- A base tile never changes under its address.
- An answer says from which kind of traffic it was made.

## Numbers of the local city

| | |
|---|---|
| Junctions, roads (each direction counts) | 38,565 and 126,124 |
| Bridges over the river | 12 |
| Size | about 20 km across |
| Tiles, zoom 10 to 16 | {{T_ALL}} |
| Drivers in the simulation | 250, of which 100 keep crossing the main bridge |
