# 0. Ride sharing: drivers, riders and matching

Length: about 7 minutes (about 900 words). Checked against: [HLD](../01-high-level-design.md), [11 diagrams](../11-system-module-service-diagrams.md), [09 API](../09-api-catalogue.md), [07 states](../07-state-diagrams.md), `application.yml`.
Acronyms spelled out: API, ETA (estimated time of arrival), GPS (Global Positioning System), HTTP.

## Scene 1: Opening (20 s)
**On screen:** title; a map with a rider and several drivers.
**Narration:** This video is presented by Jayasekhar Konduru. You tap a button, and a driver is on the way. Behind that tap, the system must find nearby drivers among thousands, offer the trip to one, and make sure that driver is not given two trips. Let us see the whole flow.

## Scene 2: The three kinds of data (80 s)
**On screen:** diagram: ride-1 :19981, ride-2 :19982; PostgreSQL :19932 (trips, offers) = durable; Redis :19979 (driver positions) = ephemeral.
**Narration:** There are two kinds of data, with opposite needs. Trips and offers must never be lost, so they live in PostgreSQL. Driver positions change every few seconds, and are useless a minute later. They live in Redis, with an expiry. If Redis is lost, every driver reappears with the next heartbeat, in three to five seconds. The service itself keeps no state.

## Scene 3: A trip, step by step (130 s)
**On screen:** INPUT: `POST /api/v1/rides {"pickup":{lat,lon},"dropoff":{lat,lon}}`. STATES: SEARCHING → OFFERED → ACCEPTED → IN_PROGRESS → COMPLETED. Driver calls: `PUT /drivers/me/location`, `GET /drivers/me/offer`, `POST /trips/{id}/accept`, `start`, `complete`.
**Narration:** Here is the input. A rider requests a ride, with a pickup and a drop off. The trip is created, searching. [pause] The service finds the nearest free driver, and writes an offer, valid for fifteen seconds. The trip is offered. The driver's app asks for its offer every few seconds. When it sees one, the driver accepts. Later the driver starts the trip, and completes it. [pause] Here is the result. A completed trip, with a fare. In between, anything can happen: the driver declines, the offer runs out, the rider cancels. Each of those sends the trip to a defined state.

## Scene 4: Finding the nearest driver (80 s)
**On screen:** map divided into cells; the rider's cell and its neighbours highlighted; drivers inside are candidates; sorted by distance; 10 candidates per round; radius 5 km.
**Narration:** Scanning every driver would be far too slow. The map is cut into cells. Each driver is filed under their cell. A query looks only at the rider's cell and the ring of cells around it, up to a radius of five kilometres. The candidates are sorted by distance, and the nearest free one gets the offer. The next video shows how the cells are named.

## Scene 5: The race that must not happen (80 s)
**On screen:** 12 riders request at the same moment; 3 drivers. RESULT: exactly 3 offers; no driver has two active trips.
**Narration:** Twelve riders request at the same instant. There are three drivers. Several riders may pick the same driver. The database settles it. Only one offer can win a driver. The others fail at once, and move to the next candidate. The test shows exactly three offers, and no driver with two active trips.

## Scene 6: What is simplified (60 s)
**On screen:** list: straight line × 1.3 at 30 km/h; drivers poll; greedy matching; geohash, not H3; no payment, no ratings, no pooling.
**Narration:** Be clear about what is simplified. Distances are straight lines, made longer by thirty percent, and times assume thirty kilometres an hour. There is no real road network. Drivers ask for offers, instead of being pushed. Matching is greedy: each request takes the nearest driver at once. And there is no payment, no ratings, no pooled rides.

## Scene 7: The proof (40 s)
**On screen:** smoke test passes on the compose stack.
**Narration:** An end to end test runs a full trip against the compose stack. It passes. Fourteen unit tests and nine integration tests cover the details.

## Scene 8: Closing (15 s)
**Narration:** Cells to find drivers, a database to keep them honest. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
