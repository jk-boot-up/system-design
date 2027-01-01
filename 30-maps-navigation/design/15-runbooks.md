# Runbooks

## Traffic is late

**You see:** alert "Traffic is late"; answers say `fading` or `usual`.
**It means:** routes are still right, with yesterday's experience instead of today's.

1. Do all nodes show it? `curl localhost:22081/api/v1/traffic` and the same on 22082. One node only: restart that node; it reads the newest speeds within a second.
2. Is the traffic role alive? `curl localhost:22083/actuator/health/readiness`.
3. Do positions arrive? Look at `maps_positions_total`. If not, the fault is in front of us: gateway, or an app release.
4. Do matched observations rise? If not, look for `stopped by` in the log of the traffic node. The worker names its error and tries again by itself.
5. Is the matcher behind? `kafka-consumer-groups.sh --bootstrap-server kafka:9092 --describe --group maps-matcher`. A growing lag needs more traffic nodes, at most four.

The aggregator's group shows no committed place. That is right: it starts five minutes back each time.

## Routes are refused with "busy"

1. Compare processor use with the number of requests. High use: add navigation nodes.
2. Low use and still busy: a long pause of the collector. Look at `jvm_gc_pause_seconds`.
3. Is somebody running comparisons? `/api/v1/routes/compare` costs as much as many routes. Close it at the gateway.

## A route leads over a closed bridge

1. Is the closure active? `GET /api/v1/closures` on the traffic role.
2. Does the node know? `closedRoads` in `GET /api/v1/traffic` of the navigation role. Zero with an active closure: the node cannot read PostgreSQL, or it has another edition of the map.
3. Is it the right road? A closure by coordinates takes the nearest road, which may be the one beside the bridge. End it and name the bridge.

## A false jam

1. Look at the bridge in `GET /api/v1/traffic`, and at the number of vehicles if you can read the topic.
2. Wait: evidence older than five minutes is gone, and the speed recovers by itself.
3. There is no switch today that ignores a road's measurements. Closing the road is the wrong tool. If this happens more than once, build that switch.

## The database is lost

Routes continue. Restore PostgreSQL. The traffic role creates the tables and fills the usual speeds by itself when they are missing. Closures and arrivals come from the backup. Until then, do not restart navigation nodes without need: a new
one would start with 80 % of the free speeds as its only experience.

## The log is lost

A new, empty Kafka is enough. The roles create the topics; within a minute of driving, matching runs again. Nothing in the log needs a backup.

## New map edition

See [deployment](03-deployment.md). Check afterwards that all nodes name the same `edition` in `/api/v1/map`.

## Everything on this computer

`./run.sh down` removes the stack with its data, `./run.sh up` builds it anew. If a port in the range 22000 to 22099 is taken, `docker compose -p maps-navigation ps` shows whether it is an old stack.
