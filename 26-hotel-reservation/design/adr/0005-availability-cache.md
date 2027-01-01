# 0005 — Search reads a cache that may be wrong for up to 30 seconds

## Context

For each booking there are about a hundred searches. A search for three nights in a city with ten hotels and three room types reads 90 counters. Search only has
to be useful; the booking has to be right.

## Options

| Option | How old an answer can be | What it costs |
|---|---|---|
| Always read PostgreSQL | Not at all | Searches and bookings share the same connections; the busiest hour hits both |
| A read replica | The replication lag | A second database; still 90 index reads per search |
| Cache with a time to live only | 30 s for every booking | Many refusals right after a night fills up |
| Delete after commit, and a time to live | Usually milliseconds, 30 s at worst | One delete per change, and a rare race |
| Write the new value into the cache | Usually milliseconds | Two writers can finish in the wrong order, and the older value wins |
| A search index fed by events | Seconds | The right answer for text and maps; too much for counters alone |

## Decision

Redis with one string per room type and night (`av:17:2027-05-14` → `7:12900`), deleted after each commit, with 30 seconds to live. A miss reads
PostgreSQL once for all missing room types. A booking never reads the cache: the conditional update decides, and a `SOLD_OUT` deletes the nights
that had promised too much.

**Why not one hash per room type?** Filling one missing night would have to renew the life of the whole hash. A wrong field could then live as long as
its neighbours are filled, which on a busy hotel means for ever.

**Without Redis** each node goes to PostgreSQL directly, and leaves Redis alone for two seconds after each failure, so not every search waits for the
timeout. At most six searches per node may do that at once. The other six connections belong to the guests who are booking.

## Consequences

- One race stays: a reader loads the old value, a booking commits and deletes, and the reader writes the old value back. It lasts at most 30 seconds and costs a guest a polite refusal, never a double booking.
- The number of rooms left is a hint, also in the text shown to guests.

## When to choose differently

- With filters on text, stars, distance and facilities, put a search index in front and keep this cache for the counters.
- If a refusal at the last step is very expensive, check the first page of results against PostgreSQL before showing it.
