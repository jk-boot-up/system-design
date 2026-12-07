# 3. Matching and offers: greedy nearest, decline and expiry

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0004](../adr/0004-greedy-matching.md), [07 states](../07-state-diagrams.md), `service/DispatchService.java`, `store/TripStore.java`, `application.yml` (`offer-ttl: 15s`, `candidates-per-round: 10`, `search-radius-m: 5000`, `sweep-interval: 1s`), [09 API](../09-api-catalogue.md).
Acronyms spelled out: API, ETA, ID (I D).

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Finding drivers is half the problem. The other half is deciding who gets the trip, and what to do when that driver says no, or says nothing.

## Scene 2: Greedy nearest (90 s)
**On screen:** INPUT: request at the rider's location; candidates within 5 km, free and fresh, sorted by distance: D1 400 m, D2 900 m, D3 1.6 km. RESULT: offer to D1.
**Narration:** Here is the input. A rider requests. Candidates are drivers within five kilometres, free, with a recent position, sorted by distance. [pause] Here is the result. The nearest gets the offer. That is greedy matching. It is simple, quick, and predictable. [pause] It is not always best. A request may take the driver that a slightly later request needed more. Production systems batch requests for a few seconds, and find the best assignment for all. The offer machinery here would be reused as it is.

## Scene 3: The offer (80 s)
**On screen:** trip `SEARCHING → OFFERED`; offer row: driver D1, expires in 15 s; guarded `UPDATE … WHERE status = 'SEARCHING'`. Driver: `GET /api/v1/drivers/me/offer` → `200` trip, or `204` none.
**Narration:** An offer is a row, with the driver and an expiry, fifteen seconds ahead. The trip moves to offered with an update that only works if the trip is still searching. The driver's app asks for its offer. It gets the trip, or two zero four if there is none. Drivers poll, in this version. A production system would push over a WebSocket, as in the chat project.

## Scene 4: Three endings (100 s)
**On screen:** ACCEPT → ACCEPTED (`409 OFFER_EXPIRED` after 15 s). DECLINE → back to SEARCHING, D1 added to the tried list. NO ANSWER → the sweeper (every 1 s) expires the offer → SEARCHING, D1 tried.
**Narration:** An offer ends in three ways. The driver accepts within fifteen seconds, and the trip is accepted. Too late, and the answer is four zero nine, offer expired. [pause] The driver declines. The trip goes back to searching, and the driver is added to the list of those already tried. [pause] Or the driver does nothing. A sweeper runs every second, and expires offers whose time is up. The same thing happens. The next nearest driver, not yet tried, gets the offer.

## Scene 5: When nobody is left (60 s)
**On screen:** no candidate → `NO_DRIVERS`; `POST /api/v1/rides` answers `202` with `OFFERED` or `NO_DRIVERS`.
**Narration:** When no candidate is left, the trip ends as no drivers. The request answer says either offered, or no drivers. The rider can try again. Each round looks at up to ten candidates.

## Scene 6: Other exits (70 s)
**On screen:** cancel: rider or driver before pickup `POST /api/v1/trips/{id}/cancel`; `409` once in progress; rider with a live trip → `409 ACTIVE_TRIP_EXISTS`; trip longer than 200 km → `400 TRIP_TOO_LONG`.
**Narration:** A rider or driver can cancel before the pickup. Once the trip is in progress, cancelling answers four zero nine. A rider cannot request a second ride while one is active. And a trip longer than two hundred kilometres is refused.

## Scene 7: Only participants (40 s)
**On screen:** `GET /api/v1/trips/{id}` by a stranger → `403 NOT_YOUR_TRIP`.
**Narration:** Only the rider and the driver can see a trip. Anyone else gets four zero three.

## Scene 8: Closing (15 s)
**Narration:** Offer to the nearest, expire fast, try the next. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
