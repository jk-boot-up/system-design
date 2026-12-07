# Video scripts

Scripts for the videos in the [video plan](../VIDEO-PLAN.md). Written first, checked against the code, rendered later.

| # | Script |
|---:|---|
| 0 | [Ride sharing: drivers, riders and matching](00-overview.md) |
| 1 | [Geohash cells and neighbour search](01-geohash.md) |
| 2 | [Driver positions in Redis](02-positions.md) |
| 3 | [Matching and offers](03-matching.md) |
| 4 | [One driver, one trip: the database enforces it](04-exclusivity.md) |
| 5 | [Fares, surge and straight-line estimates](05-fares-and-estimates.md) |

## Rules for every script

- **Pipeline:** videokit narration with Piper `en_US-amy-medium` at speed 0.8, −16 LUFS; slides laid out at 1920×1080 and encoded at 3840×2160. Files are prepared, never uploaded.
- **Scenes:** each has *On screen* (what is shown, with real values) and *Narration* (what is said). A step shows its input and its result in separate labelled boxes, input first.
- **Narration:** third-person credit in the opening ("This video is presented by Jayasekhar Konduru"); acronyms spoken letter by letter ("U R L", "H T T P"); numbers written as words; short sentences; `[pause]` marks a pause; "ID" is spoken "I D"; the closing never names another video.
- **Length:** about 130 spoken words a minute at speed 0.8, so 650 words is about 5 minutes.
- **Accuracy:** every number and name was taken from the code, the tests or the configuration, not from the design text alone; what was checked is listed in each script's header.

Checked against `ride-service` (`geo/Geohash`, `GeoIndex`, `RedisDirectory`, `service/DispatchService`, `core/Pricing`, `store/TripStore`, `application.yml`), the ADRs and [09 API](../09-api-catalogue.md).
Worked values (geohash of Oslo and Fiji, fares) were computed with the code's own formulas. Said plainly: estimates are straight line times 1.3 at 30 km/h; drivers poll for offers;
matching is greedy; nothing load tested (measured: index equals brute force on 180 queries in three regions, 12 racing riders for 3 drivers made exactly 3 offers).
