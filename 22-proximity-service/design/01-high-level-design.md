# High-level design

## The system in one picture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--the-system-in-one-picture.dark.svg">
  <img alt="The system in one picture diagram" src="diagrams/high-level-design--the-system-in-one-picture.light.svg">
</picture>

Two services, because the two questions have nothing in common but the word "near" ([decision 0009](adr/0009-two-services.md)).

## The path of a search

1. The node checks the values and makes a `Query`: centre, radius, limit, category.
2. The index covers a small circle of 100 m with cells, reads the ranges and computes the distances. If fewer than 20 places are inside, it doubles the circle, up to the radius that was asked for.
3. The 20 ids and versions go to Redis in one question. What is missing there comes from PostgreSQL and is stored for the next person.
4. The answer has the name, category, position and distance of each place.

The index does the part that is hard for a database (two dimensions, a circle, a sort by distance), and the database does what it is good at: rows by primary key.

## Why the index is in the node

200,000 places take a few tens of megabytes. Asking the memory of the same process saves a network round trip and a query, and it goes on working when the database does not. The price is
that each node has to follow the changes. [Decision 0001](adr/0001-index-in-the-memory-of-each-node.md) compares this with PostGIS and Redis; [decision 0004](adr/0004-changes-by-transaction-horizon.md) shows how the nodes follow without
losing a change.

## The three indexes

All are written by hand in the package `geo`, share one contract (`SpatialIndex`) and pass the same tests. `PLACES_INDEX` chooses the one that serves.

| | Geohash | Quadtree | Curve cells (default) |
|---|---|---|---|
| Idea | Halve longitude and latitude in turn, write the way as letters | Split a square into four when it is too full | Put the Earth into a cube, number the squares of its sides along a Hilbert curve |
| Cell size | Fixed steps of 32 in area | Follows the data | Mixed sizes, chosen for each circle |
| Dense city | Coarse fit, many candidates | Best fit | Good fit |
| Empty desert | A few empty ranges | One large leaf | A few empty ranges |
| Poles, 180th meridian | Neighbours wrap; at a pole it checks everything | Fine | Fine |
| Stored as | A text or a number: any database | Objects in memory | A number: any database |

[Decision 0002](adr/0002-cells-on-a-curve.md) has the measurements.

## The path of a movement

1. A phone sends its position over its open connection. The gate stops it if it comes too soon or is no movement.
2. If the person shares approximately, the position is snapped to the middle of its cell. From here on, nobody has the exact one.
3. A script in Redis checks the epoch, stores the position and publishes it on the person's channel, all in one step.
4. Each node with a connection of a friend hears it, computes the distance for each of its viewers, and puts a message into their outboxes.
5. A writer for each connection sends what is in the outbox. A slow phone gets the newest state and not the history.

## What happens when something fails

| What | Places | Friends |
|---|---|---|
| A node | Others take over at once; a new one loads the table before it says it is ready | Its phones connect to another node after a random wait and catch up |
| Redis | Names come from the database; the searches that meet the failure wait 100 ms; after three failures in a row Redis is left alone for a second | The live view stops; phones are told; repaired by the reconciler afterwards |
| PostgreSQL | Searches go on from memory and cache; edits get 503 | Connected people see each other; new connections and changes of settings fail |
| Network between a node and all stores | The index grows older; the age is a metric with an alarm | As for Redis |

A places node stays *ready* while the database is away. If it did not, all nodes would leave the load balancer in the same second, and an index that is a minute old would become no
search at all.

## Read next

[Data flow](02-data-flow-diagrams.md) · [Sequences](05-sequence-diagrams.md) · [Decisions](adr/README.md) · [Numbers](14-capacity-and-performance.md) · [Interview guide](16-interview-guide.md)
