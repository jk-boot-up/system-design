# 0002 — Sell a count per room type and night, and give out room numbers at check-in

## Context

A hotel has 40 double rooms. A guest books "a double", not "room 214". The system can store either which room a guest has, or only how many are
taken each night. The choice decides what a booking has to lock and how full the hotel can get.

## Options

| Option | What it costs |
|---|---|
| One row per room and night | 40 rows a night instead of one; every booking must pick a room; a hotel fills badly because of gaps |
| A reservation with a room and a date range, and an exclusion constraint | No double booking by construction, but the same gaps, and the free rooms must be found by searching ranges |
| One counter row per room type and night | One row a night. It must be shown that counting is enough |

## Decision

Counters. The reason is a fact about intervals: **if no night has more than R stays, all stays fit into R rooms, each in one room from start to
end.** Take the stays in order of arrival. A new arrival could only fail to find a room if R other guests slept there that same night, and then the
night would have R + 1 stays. `RoomPlannerTest` checks it against 3,000 random hotels.

The fact holds only while no future guest has a room number. Suppose two rooms: Alba sleeps in room 1 on Monday, and Boris was promised room 2 for Tuesday. A
guest who wants Monday and Tuesday is refused, although one room is free each night. So the room is chosen at check-in, when everybody
who already has a room is in the house and every other room is free for as long as needed.

At that point the exclusion constraint has its place: `EXCLUDE USING gist (room_id WITH =, stay WITH &&)` makes it impossible to put two guests in one room.

## Consequences

- `room_nights` has one row per type and night: 20,000 hotels with 5 types and a year ahead are 36.5 million rows, not the 1,095 million that 150 rooms per hotel would need.
- A wish such as "room 214, as last time" is a note for the desk, not a promise.
- The staff can see a preview (`/room-plan`), computed when asked and stored nowhere.

## When to choose differently

- When the room itself is the product: a named suite, a holiday flat, a seat in a theatre. Make it a room type with one room, or lock the thing itself.
- When guests pay to choose their room. Then sell those rooms from a pool of their own, so the gaps stay in that pool.
