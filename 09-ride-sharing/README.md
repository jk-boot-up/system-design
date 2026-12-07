# Ride sharing

Matching riders with nearby drivers: a **geohash grid index** over driver positions (verified against brute force), a trip state machine
with offers, decline and expiry, one-driver-one-trip guaranteed by the database, surge pricing from local demand and supply.
Java 25, Spring Boot 4.2, PostgreSQL 19, Redis 8.

| Read | |
|---|---|
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | Done/open, tools |
| [Specification](design/SPEC.md) · [Design documents](design/README.md) | Requirements, spatial index, matching, ADRs |

```
09-ride-sharing/
├─ design/
├─ services/ride-service/   geo (Geohash, GeoIndex, RedisDirectory), dispatch, pricing, REST API
├─ deploy/compose           PostgreSQL, Redis, two nodes (project "rides")
├─ deploy/k8s               Deployment, overlays, network policy
└─ tests/e2e/smoke.sh
```
Ports 19900–19999: PostgreSQL 19932, Redis 19979, nodes 19981 and 19982. Required: `RIDE_TOKEN_SECRET`.
