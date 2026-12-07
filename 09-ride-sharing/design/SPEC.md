# Ride sharing: specification
| | |
|---|---|
| Status | Draft 1 |
| Scope | Request a ride, match a nearby driver, run the trip, price it |
| Stack | Java 25, Spring Boot 4.2, PostgreSQL 19, Redis 8 |

## 1. Requirements
| ID | Requirement |
|---|---|
| F1 | Drivers report position every 3–5 s and whether they accept trips. |
| F2 | A rider requests a trip (pickup, dropoff); the system offers it to the nearest available driver within 5 km. |
| F3 | The driver accepts or declines within 15 s; a decline or silence moves the offer to the next nearest driver not yet asked; none left → `NO_DRIVERS`. |
| F4 | State machine: SEARCHING → OFFERED → ACCEPTED → IN_PROGRESS → COMPLETED; cancel before the pickup; only participants see a trip. |
| F5 | A driver is never on two active trips, a rider never in two, whatever the concurrency. |
| F6 | Fare estimate with surge from local demand/supply, shown before dispatch. |
| N1 | Nearest-driver query p99 under 50 ms at 1 M drivers (design target; not measured). |
| N2 | Location writes are cheap: 1 M drivers × 1 update / 4 s = 250 k writes/s into the index. |
| N3 | A driver who stops reporting disappears from matching in 30 s and from storage in 2 minutes. |
| N4 | Any node may serve any request; all state is in PostgreSQL and Redis. |

## 2. Spatial index
**Problem.** "Drivers within R of this point" over millions of moving points. A scan is O(fleet); a database `ST_DWithin` on rows updated every 4 s is a hot-spot of index churn.
**Geohash grid (implemented).** Interleave latitude/longitude bisection bits into a base-32 string; a cell is a key. Precision 6 ≈ 1.2 km × 0.6 km. A driver is filed in the set of its cell (`cell:{hash}`) and its latest position in a hash `drv:{id}` (TTL 2 min). A query computes the query cell, the number of rings `k = ceil(R / smallest cell side at that latitude)`, reads the `(2k+1)²` cells in one pipeline, then measures exact distance and sorts. Cost depends on drivers near the query, not on the fleet. Moving between cells = remove + add. Verified equal to brute force over 3,000 drivers × 60 queries in a dense city, at 60° N, and across the date line.
**Alternatives.** Quadtree (adaptive to density, but in-memory/tree-shaped, harder to share across nodes and to update at 250 k/s), S2/H3 (equal-area hexagons, better at poles and neighbour distance; the better production choice, see ADR 0001), Redis `GEOSEARCH` (fine to ~100 k drivers per key, single-shard hot key).
**Known limits.** Cell shape changes with latitude (handled by sizing rings from the cell's real side); at most 12 rings (≈ 7 km at precision 6 near the equator) so the radius is capped; a pole-crossing query is not supported.

## 3. Matching and concurrency
Greedy nearest-first. `offer` is a single `UPDATE trips SET status='OFFERED', driver_id=? WHERE id=? AND status='SEARCHING'`; two partial unique indexes make the database refuse a second active trip for a driver or a rider. A loser of the race simply tries the next candidate. Expired offers are found by a sweeper (`FOR UPDATE SKIP LOCKED`, safe on many nodes). A driver with an active trip is never advertised as available, whatever the app sends.
Not optimal: batching requests over a few seconds and solving an assignment problem gives lower total wait times (ADR 0004).

## 4. Pricing
`surge = clamp(1 + 0.5 × (open requests / available drivers − 1), 1, 3)` rounded to 0.1, demand counted per geohash-5 cell over the last 5 minutes. Fare = (250 + 120 × km + 30 × min) × surge, minimum 500 cents, with road km = straight line × 1.3 at 30 km/h. Final fare = estimate in version 1.

## 5. Capacity (design target)
1 M online drivers: index = 1 M hashes × ~150 B + sets ≈ 200 MB; writes 250 k/s: shard Redis by cell prefix (so a query touches few shards). Trips: 10 M/day = 115/s, trivial for PostgreSQL. Offer polling at 1 M drivers is wasteful: replace with push (open item).

## 6. Failure modes
| Failure | Behaviour |
|---|---|
| Redis down | no matching (503-class errors), trips already accepted continue (state is in PostgreSQL) |
| Node dies | another node serves; its sweeper work is picked up by others |
| Driver app dies mid-offer | offer expires in 15 s, next driver |
| Two riders pick the same driver | unique index refuses one; it proceeds to the next candidate |
