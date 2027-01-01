# High-level design

## The three problems

A map service looks like one product and is three systems with different natures.

| Problem | Nature | What it needs |
|---|---|---|
| Draw the map | Reads of files that never change, enormous in number | Caches near the user |
| Find routes | Heavy computing on data that fits in memory | Processors, preparation, no disk |
| Know the traffic | A stream of small writes that lose their value in minutes | A log, and state per road |

They meet in one place only: the weights of the roads. The design keeps them apart everywhere else, so that each can fail and grow by itself.

## Parts

```mermaid
flowchart TB
  subgraph nav["navigation role, many equal nodes"]
    API[Routes, places, matching] --> PL[Planner]
    PL --> RN[RoadsNow: current snapshot]
    TF[TrafficFeed] --> RN
    MC[Tiles] --> TC[Tile cache]
    PL --> H[Customizable hierarchy]
    RN --> H
  end
  subgraph tr["traffic role, a few nodes"]
    PC[Positions in] --> L1[/gps-positions/]
    L1 --> MW[MatchWorker]
    MW --> L2[/road-observations/]
    L2 --> AW[AggregateWorker]
    AW --> L3[/region-speeds/]
    OC[Closures, arrivals]
  end
  L3 --> TF
  OC --> DB[(PostgreSQL)]
  DB --> RN
```

**The map (`core.city`).** `CityGenerator` bends a lattice of streets into a round city with ring motorways, avenues, parks, a lake and a river. The same seed gives the same ids on every
node, so messages can name a road by a number. The graph lies in plain arrays: an object for each road would cost more memory for its header than for its content.

**The planner.** It is a pure function of a snapshot and a request. It keeps the scratch memory of searches in a small pool, twice the number of processors. The pool is also the brake: when
all places are taken for a quarter of a second, the node answers "busy" instead of queueing without end.

**RoadsNow.** One thread gathers news and makes snapshots; all other threads only read a reference. See [decision 0002](adr/0002-snapshot-swap.md).

**The matcher and the aggregator.** Two stages, because one groups by vehicle and the other by road. See [decision 0003](adr/0003-regions-from-separators.md).

**The map page.** Three small modules without a library: one reads tiles, one draws, one talks to the person.

## Why one program with three roles

Both real roles need the same map, the same grid of roads and the same message formats. As two builds, these would be a shared library with versions, and a mismatch would show as speeds on wrong
roads. As one image, a release carries both sides of every format. The roles are still deployed, scaled and restarted separately. Once teams grow apart, the core package is where to cut.

## What is where when something fails

| Lost | What drivers see |
|---|---|
| One navigation node | Nothing; the others answer |
| All traffic nodes, or Kafka | Routes with traffic that fades over 15 minutes into the usual speeds |
| PostgreSQL | Routes as before; closures cannot be changed |
| Everything but one navigation node | Routes, map and names still work |

## The hard parts, and where to read on

- Fast searches although weights change: [decision 0001](adr/0001-customizable-hierarchy.md) and the scenarios "Climbing the hierarchy" and "New traffic, new numbers" of the [walkthrough](walkthrough/index.html).
- Seeing a jam before the cars have left it: [decision 0006](adr/0006-map-matching.md).
- An arrival time that knows the rush hour is coming: [decision 0005](adr/0005-arrival-time.md).
