# 04 Data design
PostgreSQL: `trips(id, rider_id, driver_id, status, pickup/dropoff coordinates, pickup_cell geohash-5, surge, estimate_cents, final_cents, offer_expires_at, cancel_reason, …)`; `trip_offers(trip_id, driver_id, offered_at, outcome) PK(trip_id, driver_id)` (who has been asked).
Indexes: unique `driver_id` where status in (OFFERED, ACCEPTED, IN_PROGRESS); unique `rider_id` where status in (SEARCHING … IN_PROGRESS); `(pickup_cell, created_at)` for open demand; `(offer_expires_at)` for the sweeper.
Redis: `drv:{id}` hash `{lat, lon, ts, cell, av}` TTL 2 min; `cell:{geohash6}` set of driver ids.
