# 5. The waiting room and the on-sale rush

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0004](../adr/0004-redis-waiting-room.md), [14 capacity](../14-capacity-and-performance.md), `service/WaitingRoom.java`, `application.yml` (`admit-interval: 1s`, `pass-ttl: 10m`, `seat-map-cache: 1s`), tests `theWaitingRoomLetsBuyersInInOrderAtTheChosenRate`, `manyBuyersManySeatsNeverSellASeatTwice`. The arithmetic is from document 14; throughput was not measured.
Acronyms spelled out: API, TTL, Lua, SQL.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Correctness is not enough on sale day. If fifty thousand people hit the database at once, even a correct system falls over. The waiting room protects it.

## Scene 2: The stampede in numbers (100 s)
**On screen:** INPUT: 50,000 buyers × about 3 attempts = 150,000 hold attempts. A hold ≈ 1 to 2 ms of database time → one primary does 3,000 to 5,000 a second. RESULT: 30 to 50 seconds of database time; latency explodes. With the waiting room: 500 admitted a second × 3 ≈ 1,500 transactions a second; the line drains in about 100 s.
**Narration:** Here is the input. Fifty thousand buyers, each trying about three times. That is a hundred fifty thousand attempts. A hold is one to two milliseconds of database time. So one database handles three to five thousand a second. [pause] The result is thirty to fifty seconds of work, arriving in one burst. Latency explodes, and everyone retries, making it worse. [pause] With a waiting room that admits five hundred buyers a second, the database sees about fifteen hundred transactions a second. That is comfortable, and the line empties in about a hundred seconds. These are calculations, not measurements.

## Scene 3: The line (120 s)
**On screen:** Redis: `wr:{event}:next` counter (INCR); `wr:{event}:admitted`; `wr:{event}:t:{user}` ticket (6 h); `wr:{event}:pass:{user}` (10 min). INPUT: buyer joins → ticket 137. admitted = 100 → position 37, not admitted. Next second admitted = 150 → ticket ≤ admitted → pass issued.
**Narration:** The line is three numbers in Redis. A counter hands out tickets. A second number says how far the line has been let in. Each buyer's ticket is stored. [pause] Here is the input. A buyer joins and gets ticket one thirty seven. Admitted is one hundred. The position is thirty seven. [pause] A second later, admitted is one fifty. The ticket is at or below it, so the buyer gets a pass, valid for ten minutes. Joining again returns the same ticket. Nobody loses their place by refreshing.

## Scene 4: Admitting at a chosen rate (90 s)
**On screen:** every second, on any node: the `tick` key is set only if absent (900 ms) → one node runs the script: `admitted = min(issued, admitted + rate)`. Event setting: `admitPerSecond`, default 50.
**Narration:** Who moves the line? Every node tries once a second. A key with a short life, set only if absent, lets just one node win each second. That node runs one small Lua script. It adds the rate to the admitted number, but never beyond the tickets issued. The rate is a setting of the event, fifty a second by default. [pause] Because it is atomic in Redis, any node can serve any call.

## Scene 5: The gate (60 s)
**On screen:** `POST /api/v1/events/{id}/holds` without a pass → `403 NOT_ADMITTED`. Events without a waiting room: no check. Endpoint: `POST` and `GET /api/v1/events/{id}/waiting-room` → `{ticket, position, admitted}`.
**Narration:** The gate is in the hold call. For an event with a waiting room, no pass means four zero three, not admitted. Events without a waiting room do not check. A buyer polls the waiting room call for the position, until admitted.

## Scene 6: The seat map (50 s)
**On screen:** 50,000 buyers refresh every 2 s = 25,000 reads a second; one query per node per second thanks to a 1 s cache.
**Narration:** The seat map is a separate worry. Fifty thousand buyers refreshing every two seconds is twenty five thousand reads a second. Each node keeps the map for one second. So the database sees one query for each node, each second. The map can be a second old. The hold itself is always exact.

## Scene 7: If Redis is lost (50 s)
**On screen:** Redis lost → the line is lost; buyers rejoin; no sale is lost. The test: 300 buyers, 100 seats → exactly 100 sold, none twice.
**Narration:** If Redis is lost, the line is lost. Buyers join again. No sale and no seat is affected, because the sale lives in PostgreSQL. [pause] The test sends three hundred buyers for one hundred seats. Exactly one hundred are sold, and none twice.

## Scene 8: Closing (15 s)
**Narration:** Let people in at the speed the database can take. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
