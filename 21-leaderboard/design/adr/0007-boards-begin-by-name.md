# 0007 A new board begins by its name, and closing is a separate step

## Context

At midnight UTC the daily board starts from zero, on Monday the weekly one as well, and every fourth Monday the season. Around that moment scores arrive on all nodes. Afterwards the old board has to be final: medals depend on it.

## Options

| Option | Good | Costs |
|---|---|---|
| A job empties the board at midnight | one key per kind | runs at the worst second; a late or repeated job deletes new scores; the old board is gone |
| A job renames the board at midnight | the old board is kept | scores between midnight and the rename land in yesterday's board; needs exactly one runner |
| **The board's id is computed from the time of the score** | nothing happens at midnight | old keys have to be removed later |

## Decision

`BoardWindows.at(time)` gives `daily-2026-12-31`, `weekly-2026-W53` and `season-12`. It is a pure function in UTC. The first score after midnight creates the new board. Nobody has to be awake for it.

Closing is done later by `BoardCloser`. It waits for 60 seconds, because a score stamped at 23:59:59.9 may commit after midnight; a transaction may take 5 seconds at most, so after 60 nothing is on its way. It then writes places, medals and `closed_at` in one transaction. The row lock on the board makes it happen once, however many nodes try.

It counts in PostgreSQL. Medals are not given out from a copy.

## Consequences

- Yesterday's board can still be read by its id, for as long as the rows are kept.
- A score that a moderator approves after the day was closed counts for the week and the season, but no longer for the day.
- Sorted sets of old boards disappear one hour after the end, by expiry.
- Everybody's day ends at midnight UTC, which is the afternoon in California.

## When to choose differently

- **A day in local time**: put the region into the name, `daily-eu-2026-12-31`, and give each player one region. One board with every player's own midnight is not possible: the board would not be the same for two viewers.
- **Rolling windows** ("the last 24 hours"): names do not help. Keep one small board per hour and merge 24 of them. That works for the head and not for ranks.
