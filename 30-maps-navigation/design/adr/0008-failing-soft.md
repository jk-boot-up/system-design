# 0008 Routes depend on nothing that is not in the node

## Context
A driver at a junction needs an answer now. The traffic feed, the log and the database will each fail some day.

## Options
| Option | Costs |
|---|---|
| Fail when traffic is missing | The road network is unchanged, and yet nobody gets a route |
| Use the last known traffic for ever | An hour later, a jam that has gone sends everybody round |
| **Last known traffic with falling weight, then usual speeds** | For some minutes answers are slightly worse, and must say so |
| Ask the traffic service for each request | Its latency and its failures become ours; about 200 lookups per route |

## Decision
Each navigation node holds the whole map, the usual speeds, the newest traffic and the closures in memory. A measurement loses half its weight in five minutes and is ignored after fifteen. The
answer names its source: `live`, `fading` or `usual`. Without a database at the start, 80 % of the free speed stands in for the usual speed. The health check does not include the
database or the log, so a broken neighbour does not take all nodes out of service.

## Consequences
- The test class `NavigationAloneTest` runs all requests of a driver with neither database nor log.
- Memory limits the map per node. One node holds a city here and could hold a country; for the planet, regions are placed on groups of nodes.
- A road that was closed while the database is away stays unknown until it returns. Closures are the one thing where an old answer can be plainly wrong, hence the alert on their age.

## When to choose differently
Where a wrong route costs lives, as for ambulances with closed tunnels, refuse to answer with old closures and say why.
