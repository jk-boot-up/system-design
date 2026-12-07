# 01 High-level design
**Components.** `booking-service` (stateless nodes: REST API, scheduled sweeper and waiting-room controller), PostgreSQL (events, seats, holds, bookings), Redis (waiting room), payment provider (simulated).
**Read path.** `GET /events/{id}/seats` is served from a 1-second per-node cache of one SQL query (a stale "available" only loses the race at hold time); counts are one aggregate query.
**Write path.** Hold and confirm as in SPEC §3. All contention is in PostgreSQL, on seat rows; different seats never contend.
**Hot seat.** Everyone wants the front row: the row lock serialises those buyers (microseconds each); losers get 409 immediately after their turn and pick another seat. The waiting room caps the number of simultaneous contenders.
**Scaling.** Add nodes for connections; scale PostgreSQL by event (shard on `event_id`; no query crosses events). One huge event is limited by one primary: ~5–10 k hold transactions per second (see 14).
