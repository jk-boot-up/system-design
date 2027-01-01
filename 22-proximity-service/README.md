# Proximity service

*What is near me, and which of my friends are?* Two questions with one word in common and nothing else, so two services:

- **Places** finds cafés and pharmacies around a position. Three spatial indexes are written by hand (geohash, quadtree, and cells on a Hilbert curve like Google's S2), pass the same tests, and are measured against each other and against PostGIS.
- **Friends** shows moving friends on a live map, across nodes, over WebSocket and Redis channels, without giving away more than each person allows.

Java 25, Spring Boot 4.2, PostgreSQL 18 with PostGIS 3.6, Redis 8.4.

**Start here:** [the animation, read aloud](design/walkthrough/index.html) · [high-level design](design/01-high-level-design.md) · [interview guide](design/16-interview-guide.md) · [all documents](design/README.md) · [status](STATUS.md) · [prerequisites](PREREQUISITES.md)

## Run it

```bash
./run.sh up        # builds and starts six containers, 1.8 GB of memory at most
./run.sh demo      # the story in the terminal
./run.sh load      # a minute of load on both services
./run.sh test      # all tests, with real stores in containers
./run.sh down      # stops everything and deletes the data
```

Then open **http://localhost:21200**, the cell explorer: move the circle, and see which cells each index opens and how many places it has to check.

## What to look at

| If you want to see | Look at |
|---|---|
| How a point on Earth becomes one number, and why near points get near numbers | [`Cell.java`](services/places-service/src/main/java/com/jkbootup/proximity/geo/Cell.java) |
| How a circle is covered with cells | [`CellIndex.java`](services/places-service/src/main/java/com/jkbootup/proximity/geo/CellIndex.java) |
| Geohash with its neighbours; a quadtree that splits and merges | [`GeohashIndex.java`](services/places-service/src/main/java/com/jkbootup/proximity/geo/GeohashIndex.java), [`QuadtreeIndex.java`](services/places-service/src/main/java/com/jkbootup/proximity/geo/QuadtreeIndex.java) |
| One set of tests for all indexes, at the pole and on the 180th meridian too | [`IndexContractTest.java`](services/places-service/src/test/java/com/jkbootup/proximity/geo/IndexContractTest.java) |
| How nodes follow a table without losing the change of a slow transaction | [`IndexFeed.java`](services/places-service/src/main/java/com/jkbootup/proximity/places/IndexFeed.java), [decision 0004](design/adr/0004-changes-by-transaction-horizon.md) |
| How a movement on node 1 reaches a phone on node 2 | [`Hub.java`](services/friends-service/src/main/java/com/jkbootup/proximity/friends/Hub.java), [`Bus.java`](services/friends-service/src/main/java/com/jkbootup/proximity/friends/Bus.java) |
| Attacks on an approximate position, written as tests | [`PrivacyTest.java`](services/friends-service/src/test/java/com/jkbootup/proximity/friends/core/PrivacyTest.java) |

## What was decided, and why

Nine [decision records](design/adr/README.md), each with the price of the alternatives. The three that come up in every interview:
[why cells on a curve](design/adr/0002-cells-on-a-curve.md), [why the search stops early](design/adr/0003-stop-when-enough.md), [why a channel for each person](design/adr/0006-one-channel-for-each-person.md).

## What runs on this computer and what does not

| Part | Here | What stands in for it |
|---|---|---|
| Search, three indexes, PostGIS, change feed, cache, friends on two nodes, privacy, failures | **Runs** | – |
| 200 million places | Does not: about 150 bytes each make 30 GB, and this computer has 8 GB | 200,000 generated places with a city as dense as a real one |
| Eight shards by ranges of cells | Not built: with 200,000 places there is nothing to divide | The arithmetic and the borders in [14](design/14-capacity-and-performance.md) |
| 10 million connected phones | Does not: 13.3 million deliveries a second need about a hundred nodes | 1,000 phones with 10 friends each, on two nodes |
| Redis cluster with sharded channels | Not run: one small Redis is enough for the local load | Keys already carry the hash tag; described in [0006](design/adr/0006-one-channel-for-each-person.md) |
| A read replica | Not in the stack, to save 300 MB | `ReplicaIT` starts a real one and checks the feed's rule on it |
| Kubernetes | Files are rendered, not applied: a cluster would take the memory that the stack needs | Compose with two nodes of each service |
| H3 (hexagons) | Not written: its tables are large and add nothing to the comparison | Discussed in [0002](design/adr/0002-cells-on-a-curve.md) |

## Ports

All on 127.0.0.1: places 21200 and 21201 · friends 21210 and 21211 · PostgreSQL 21232 · Redis 21279. Compose project: `proximity-service`.
