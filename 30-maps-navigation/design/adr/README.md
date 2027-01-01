# Decision records

| Record | In one sentence |
|---|---|
| [0001](0001-customizable-hierarchy.md) | The order of junctions comes from the map; traffic only fills in numbers |
| [0002](0002-snapshot-swap.md) | Weights are replaced as a whole, so no search mixes two moments |
| [0003](0003-regions-from-separators.md) | Vehicles are partitioned by vehicle, roads by region, and the regions come from the routing order |
| [0004](0004-tiles.md) | Far views at start, near views on demand, traffic as its own layer |
| [0005](0005-arrival-time.md) | What is measured now counts less, the later the road is reached |
| [0006](0006-map-matching.md) | A series of positions is judged as a whole |
| [0007](0007-state-from-the-log.md) | Five minutes of traffic live in memory and are read again after a crash |
| [0008](0008-failing-soft.md) | Routes work without traffic, log and database |
