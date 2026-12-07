# 2. Driver positions in Redis

Length: about 5 minutes (about 650 words). Checked against: [ADR 0003](../adr/0003-redis-positions-ephemeral.md), `geo/RedisDirectory.java`, `geo/GeoIndex.java`, `application.yml` (`location-max-age: 30s`), [09 API](../09-api-catalogue.md).
Acronyms spelled out: TTL (time to live), API, GPS.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. A driver's position is the most frequently changing data in the system. And the least valuable, a few seconds later. It deserves a different store than a trip.

## Scene 2: The heartbeat (80 s)
**On screen:** THE REQUEST: `PUT /api/v1/drivers/me/location {"lat":59.9139,"lon":10.7522,"available":true}` every 3 to 5 seconds. THE RESULT: `204`. Redis: driver record with position and time; driver id in set `cell:u4xsud`.
**Narration:** Every few seconds the driver's app sends its position, and whether it is available. The service finds the cell, files the driver id in that cell's set, and stores the position and the time. If the driver moved to another cell, it removes them from the old one. The answer is two zero four.

## Scene 3: Nothing is persisted (80 s)
**On screen:** "not in PostgreSQL"; entries expire after 2 minutes.
**Narration:** None of this goes to the database. A position is stale in seconds. Writing every heartbeat of every driver to a durable store would be waste, and a heavy load. The entries expire after two minutes, so a driver who vanishes disappears by themselves.

## Scene 4: Stale and lazy cleanup (90 s)
**On screen:** timeline: driver last seen at t = 0; at t = 40 s a query reads the cell → driver found, age 40 s > 30 s → ignored and removed from the cell set.
**Narration:** Matching has its own rule. It ignores any position older than thirty seconds. A driver whose phone lost signal is not offered trips. [pause] The sets in the cells are cleaned lazily. When a query finds a member whose record is gone or too old, it removes that member. No background job is needed.

## Scene 5: If Redis is lost (60 s)
**On screen:** Redis restarted empty → drivers reappear with their next heartbeat, 3 to 5 seconds.
**Narration:** If Redis is lost, the loss is short. Within three to five seconds each driver sends a heartbeat, and the map fills again. For a short moment, riders may see no drivers. No trip is lost, because trips are in PostgreSQL.

## Scene 6: Going offline (30 s)
**On screen:** `DELETE /api/v1/drivers/me/location` → `204`.
**Narration:** A driver who stops working sends a delete, and leaves the map at once.

## Scene 7: Closing (15 s)
**Narration:** Keep fast, disposable data in a fast, disposable store. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
