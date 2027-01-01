# Database design

Data lives in three places, chosen by how it is used: arrays in memory for what every route reads, a log for what streams, and PostgreSQL for the little that people decide or want to look up later.

## Tables

```mermaid
erDiagram
  USUAL_SPEED {
    text edition PK
    smallint slot PK "hour of the week, 0 to 167"
    bytea kmh "one byte per road"
  }
  CLOSURE {
    text id PK "chosen by the operator"
    text edition
    integer[] roads
    text reason
    timestamptz created_at
    timestamptz removed_at "null while closed"
  }
  TRIP_RESULT {
    uuid trip_id PK "chosen by the client"
    timestamptz arrived_at
    integer metres
    integer predicted_seconds
    integer actual_seconds
  }
```

**`usual_speed`: 168 rows, not 21 million.** One row per road and hour would be 126,124 × 168 = 21.2 million rows, over a gigabyte with row headers and index. As one value per hour it is 168 × 126,124 bytes =
21 MB. The access decides: a node reads everything once at start, and nobody asks for a single road. The price is that changing one road means rewriting a value of 123 KB, which a nightly job can afford.

**`closure`: the operator names it.** Sending the same closure again gives the same result; the same name for another closure is a conflict. A closure is ended, not deleted, because "why was the bridge avoided on Tuesday" is
a question that will come. A partial index holds only the active ones, which are read every two seconds by every node.

**`trip_result`: no place, no vehicle.** The error of predictions can be studied by length and hour. Adding "from" and "to" would make better statistics and a register of movements.

## Topics

| Topic | Key | Partitions | Kept | Why |
|---|---|---|---|---|
| `gps-positions` | Pseudonym | 4 | 1 hour | Order per vehicle; enough to read again after a crash |
| `road-observations` | Region | 4 | 1 hour | The aggregator rebuilds five minutes from it |
| `region-speeds` | Region | 1 | Newest per key | A table in the form of a log |

## Arrays in memory

The road graph is stored in compressed sparse rows. The outgoing roads of junction *v* have the ids `head[v]` to `head[v+1] − 1`, so a search reads neighbours from adjacent memory.

| Array | Entries | Bytes for this city |
|---|---|---|
| Position of junctions | 2 × 38,565 | 0.3 MB |
| Roads: from, to, length, twin, name, class, order by end, arc | 126,124 | 3.7 MB |
| Arcs of the hierarchy: from, to | {{CC_ARCS}} | {{MB_ARCS}} MB |
| One snapshot: two times and two middle junctions per arc | {{CC_ARCS}} | {{MB_SNAP}} MB |
| Usual speeds | 168 × 126,124 | 21 MB |

An arc keeps the junction in the middle of its best triangle. That costs half of the snapshot's memory and saves a search through triangles when a route is unpacked.

## Which store for what, and what was refused

- **PostGIS for the roads:** made for questions such as "which roads cross this area", with a tree on disk. The matcher asks for nearby roads for every position; a grid in memory answers that without leaving the process.
- **A graph database for routes:** it follows edges one by one like Dijkstra, and has no place for a prepared hierarchy.
- **Redis for the speeds:** would work as the hand-over between traffic and navigation. The compacted topic does the same and saves one system.
