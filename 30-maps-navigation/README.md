# Maps and navigation

A map that you can move, routes through a city of 38,565 junctions in under a millisecond of search, and live traffic that the system learns from nothing but the positions of the
drivers. Slow a bridge down in the simulated world, and a minute or two later the routes go another way, although nobody told the navigation.

The city, its streets and its names are invented by the code from a fixed seed. The search methods, the map matching, the tile format and the map page are written by hand; Java 25, Spring
Boot, Kafka and PostgreSQL do the rest.

![The map page with a route](design/images/directions.png)

## Run it

```bash
./run.sh up      # builds and starts seven containers, then open http://localhost:22081
./run.sh demo    # a route, five searches compared, a jam that the system finds by itself
./run.sh test    # unit, container and smoke tests
./run.sh load    # routes, tiles and positions under load, about a minute
./run.sh down    # removes everything again
```

On the page: click two points or type a name; look at "Searches" to see how much of the city each method touches; let "Map matching" find a street again from noisy positions.

## What is inside

| Read | For |
|---|---|
| [Walkthrough, animated and read aloud](design/walkthrough/index.html) | The ideas in motion |
| [Specification](design/SPEC.md) and [all design documents](design/README.md) | What it does and how |
| [Decision records](design/adr/README.md) | Why this and not that |
| [Capacity and performance](design/14-capacity-and-performance.md) | Arithmetic, measured numbers, limits |
| [Interview guide](design/16-interview-guide.md) | Leading this conversation in 45 minutes |
| [Status](STATUS.md), [prerequisites](PREREQUISITES.md) | What was run; what you need |

```
services/maps-service/      one program, three roles
  core/route                Dijkstra, two-way, A*, classic and customizable contraction hierarchy
  core/match  core/traffic  map matching; speeds, trust, arrival time
  core/tile   core/city     vector tiles; the generated city
  app/                      navigation, traffic, fleet; HTTP, Kafka, SQL
  resources/static          the map page, three small modules without a library
deploy/                     compose stack; Kubernetes base and overlays
tests/                      smoke test, page test in Chromium, load test
```

## The result in one table

One thread, the same random trips on free roads, this computer:

| Method | Junctions looked at | Mean time | When traffic changes |
|---|---|---|---|
| Dijkstra | {{DJ_J}} | {{DJ_US}} µs | nothing to do |
| A* | {{AS_J}} | {{AS_US}} µs | nothing to do |
| Classic contraction hierarchy | {{CH_J}} | {{CH_US}} µs | {{CH_BUILD}} ms, everything again |
| **Customizable hierarchy, used here** | {{CC_J}} | {{CC_US}} µs | {{CC_NEW}} ms |

## What runs on this computer and what does not

| Subject | Here | Not here, and why |
|---|---|---|
| Size of the map | A city of 126,124 road directions; the benchmark also runs one with 513,199 | The world has over a billion. At the 29 bytes per road and 24 bytes per arc of this code, with about 6 arcs per road, that is some 200 GB |
| Cutting the graph over nodes | The regions exist and partition the traffic; each node holds the whole map | Searching across nodes makes sense only when the map does not fit into one; the design describes it, the code does not do it |
| Live traffic | 250 simulated drivers, 125 positions a second, through the full pipeline | Ten million positions a second would need some hundred brokers; the load test shows what one node takes |
| Usual speeds | Taken from the simulated world, without its moods and jams | They need weeks of observations; the job that would learn them is not written |
| Kafka | One broker, no copies | Three brokers take over 1 GB; replication would not show anything about maps |
| Kubernetes | Rendered with `kubectl kustomize` | A cluster beside the stack does not fit into 8 GB |
| Delivery network | Cache headers are set and tested | Needs machines in many places |
