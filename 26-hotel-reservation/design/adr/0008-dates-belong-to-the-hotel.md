# 0008 — Nights are dates of the hotel; deadlines are instants

## Context

A guest in Honolulu books a hotel in Tokyo on a server in Dublin. "Tonight" means three different dates. A stay is a list of calendar nights; a cancellation deadline is a moment.

## Options

| Option | What it costs |
|---|---|
| Store check-in and check-out as UTC timestamps | A night can fall on two dates, and nights must be cut out of instants in every query |
| Store dates, and use the server's date for "today" | The last evening of each day is wrong for half of the world |
| Dates in the hotel's calendar, and instants for deadlines | Every use of "today" needs the hotel's zone |

## Decision

- `night`, `check_in` and `check_out` are of type `date`, with no zone. They mean the hotel's calendar.
- `expires_at` and `cancel_by` are `timestamptz`: one moment for everybody.
- The hotel stores a zone name, `Europe/Berlin`, never an offset. Offsets change twice a year, and the API refuses them.
- "Today" is `HotelTime.businessDate`: the hotel's local time minus six hours. A guest who arrives at one in the morning still gets the night that has already begun.
- The deadline is computed once, at booking time, from "3 p.m., two days before" on the wall clock, and is stored. Over a clock change those two days last 47 or 49 hours.

## Consequences

- The night audit asks for each hotel whether its own day is over. One query does it: `now() AT TIME ZONE h.zone`.
- If a government changes the clock rules after a booking, the stored deadline keeps the old hour. The guest was shown that moment, so the promise stands.

## When to choose differently

- Rooms by the hour need instants on both sides, and the exclusion constraint on a range of timestamps instead of nightly counters.
