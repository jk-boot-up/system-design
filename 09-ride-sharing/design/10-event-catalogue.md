# 10 Event and message catalogue
Everything is request/response and polling in this version; there is no broker. The messages and what a push version would emit:
| Message | Today | Notes |
|---|---|---|
| location update | `PUT /drivers/me/location` every 3–5 s | last write wins; TTL 2 min |
| offer | trip row `OFFERED` with `driver_id`, `offer_expires_at`; driver polls `GET /drivers/me/offer` | 15 s to answer |
| trip state change | rider polls `GET /trips/{id}` | – |
| Open item: push events | `OfferMade{trip, driver}`, `OfferExpired`, `TripStateChanged{trip, from, to}` over WebSocket or a topic | would remove polling (SPEC §5); at-least-once is fine because every transition is guarded by the current status |
| Open item: analytics | `TripCompleted{trip, fare, km, minutes}` to a log for billing, payouts and surge tuning | project 05 can send receipts |
