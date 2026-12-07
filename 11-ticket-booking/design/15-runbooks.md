# 15 Runbooks
**Before an on-sale**: scale nodes, check Hikari pool vs PostgreSQL `max_connections`, enable the waiting room with `admitPerSecond` sized to what the primary can take (measure with a rehearsal), confirm edge rate limits.
**Database saturated during the sale**: lower `admitPerSecond` (the queue absorbs it); do not add nodes (more connections hurt). Seat-row contention is by design short; long waits mean slow transactions: check for long-running queries.
**A buyer paid but has no booking**: look up the hold: `PAYING`/`EXPIRED` with a successful provider charge under key `holdId:token` → refund by key or complete the booking if the seats are still theirs; the confirm retry with the same token charges once and finishes.
**Seats stuck HELD**: expired holds count as free; if the map still shows HELD, it is the sweeper's tidy-up lagging (5 s) — not a correctness issue. To force: run the sweep query.
**Redis lost**: waiting-room events refuse holds (fail closed) until Redis returns; ticket numbers restart: re-open the room; other events unaffected.
**Event cancelled**: mark the event closed; refund bookings by provider key; the data stays for audit.
**Hold TTL change**: configure per event; applies to new holds only.
