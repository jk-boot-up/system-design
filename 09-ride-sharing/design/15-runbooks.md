# 15 Runbooks
**Everyone gets NO_DRIVERS**: Redis reachable? Are location updates arriving (keys `drv:*` count)? Drivers marking `available=true`? Radius config (`search-radius-m`)? A busy city with no drivers is real supply shortage: surge reflects it.
**Redis lost**: the index refills within one update interval (3–5 s) as drivers report; trips in PostgreSQL are unaffected; expect a short burst of NO_DRIVERS.
**Offers not expiring**: sweeper runs on every node (`ride.sweep-interval` 1 s); check logs and that PostgreSQL accepts `SKIP LOCKED` queries; expired offers can be fixed by hand with `UPDATE trips SET status='SEARCHING' WHERE status='OFFERED' AND offer_expires_at < now()` (then the next sweep re-offers).
**A driver stuck "busy"**: look for an old ACCEPTED/IN_PROGRESS trip; an operator may set it to CANCELLED/COMPLETED to release the unique index.
**Hot area** (event crowds): matching cost depends on drivers near the pickup; if one Redis shard saturates, shard by a coarser geohash prefix and rebalance.
**Wrong surge**: check demand count per geohash-5 cell and the available count; the formula is clamped to 1–3.
