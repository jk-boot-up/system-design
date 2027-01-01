# 0001: The whole index in the memory of each places node

Status: accepted

## Context

Searches outnumber changes by far: 5,800 a second against 2.3, if 100 million people search five times a day and 0.1 % of 200 million places change daily. A search needs positions and categories
of thousands of places, and the names of twenty. Places are public and may be a second old.

## Options

| Option | What it costs |
|---|---|
| PostGIS answers each search | One query and one round trip for each search; replicas for the load; no search while the database is away. Nothing else to build: the smallest system that works |
| Redis `GEOSEARCH` | A sorted set with a 52-bit geohash for each category. One more copy to keep right, one thread for all searches of a set, a round trip for each |
| Elasticsearch or OpenSearch | Right when text and ratings count as much as distance; a cluster that wants gigabytes before it answers the first question |
| **Every node holds an index of all places** | Memory on each node: 122 bytes for each place as measured (82 for the structure, 40 for the point). Nodes must follow the changes and load at the start |

## Decision

Each node holds the whole index. PostgreSQL remains the only truth, and no write goes anywhere else. Nodes follow the table ([0004](0004-changes-by-transaction-horizon.md)). Names are not in the
index, because they are large and only twenty are needed ([0005](0005-cache-details-by-version.md)).

`PlaceStore.within` asks PostGIS the same question. It serves the comparison page and is the judge in `PlacesIT.theIndexAndPostgisGiveTheSameAnswers`.

## Consequences

- No search waits for the network to find its places, and searches go on while the database is away (`PlacesIT.withoutTheDatabaseKnownPlacesAreStillFoundAndWritesSaySo`).
- Adding a node adds full capacity, with no shared bottleneck but the 20 names.
- 200,000 places × 122 bytes = 24 MB: nothing. 200 million = 24.4 GB: too much for a 4 GB node, so the world must be cut into ranges of cells then. That is a second system to run, and it
  comes only with that size.
- A node is ready only after it has loaded everything. A new version of the program takes longer to start, and the start-up limit in Kubernetes is five minutes.
- Nodes are equal in the end and not at every moment: two searches in the same second may differ by a place added just now.

## When to choose differently

Start with PostGIS when there are fewer than some hundred searches a second: one index in one database, no feed, no copies. Choose the search engine when people type "quiet café with power
sockets". Keep only *your* range in memory when the things move, as cars do, and never write them to the database at all.
