# 0001 — One conditional update per night keeps rooms from being sold twice

## Context

A stay of three nights takes a room from three counters. All three must have room, or none may change. Many guests can ask for the same
nights in the same millisecond, at different nodes. A plain "read, compare, write" loses: two guests read `held = 4`, both see that five is allowed,
and both write 5. The counter looks right, but six guests were promised five rooms. No constraint on the counter can notice it.

## Options

| Option | How it protects | What it costs |
|---|---|---|
| Read, then write (unprotected) | Nothing | Rooms sold twice; the laboratory shows it on demand |
| `SELECT … FOR UPDATE` in date order | The rows are locked before they are read | One more round trip while the lock is held; easy to reason about |
| Version column, retry | The write is refused if the row has moved | On a wanted night most work is thrown away and repeated; needs a retry limit |
| `UPDATE … WHERE held + sold + n <= sell_limit` | The database compares and adds under one row lock | The rule lives in SQL; the refusal does not say which night was full |
| `SERIALIZABLE` transactions | The database finds the conflict | Retries as above, for every statement of every transaction |
| A lock in Redis per room type and night | Only one holder at a time | A second system that must be right about time; the lock can expire while its holder is still writing |

## Decision

The conditional update is the default. The nights are sent as one batch in date order, so a stay costs one round trip whatever its length, and two
overlapping stays always wait in the same direction and cannot deadlock. If one night answers "0 rows", the transaction rolls back and the other
nights are given back with it. A separate read afterwards names the full nights for the guest.

`CHECK (held + sold <= sell_limit)` stays on the table as a second line of defence: it stops any future code that adds without asking.
The two alternatives that also work are kept behind `HOTEL_STRATEGY`, so they can be measured on the same tables. The unprotected one can only run in
the laboratory, on its own tables; the service refuses to start with it.

## Consequences

- The nights are the last rows a hold touches. They stay locked for one round trip and the commit, not for the whole transaction.
- Bookings of one room type for one night still go one after the other. Measured on one node, without HTTP: 2,180 stays of three nights a second with the conditional update, 1,145 with versions (and 1,106 repeated tries), 911 with `FOR UPDATE`, which ran first on colder code. See [chapter 14](../14-capacity-and-performance.md).
- With the version column, `Moved` is a normal event. After eight tries the guest gets `503 BUSY` with the advice to repeat the request.

## When to choose differently

- **Pessimistic**, when the decision needs more than one comparison, for example rules such as "no arrival on Saturday unless seven nights". Over the whole booking the difference is small, because at 40 bookings a second all three are far from their limit.
- **Optimistic**, when people edit the same record for minutes and collisions are rare: price lists, hotel descriptions.
- **A queue per room type**, when one night is wanted thousands of times a second. No hotel is; a concert is.
