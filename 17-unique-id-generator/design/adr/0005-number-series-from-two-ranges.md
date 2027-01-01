# 0005 Number series from ranges, two at a time

## Context
Some numbers are for people: an order number that is read out on the telephone, a customer number on a letter. A 19-digit identifier is too long for that. These
numbers should start small, need not be ordered across nodes, and may have gaps.

## Options
| Option | What it costs |
|---|---|
| One update of a counter row for every number | A round trip and a disk flush for each. All callers queue for one row lock: with a flush of 1 ms, no more than 1000 a second |
| A PostgreSQL sequence with `CACHE` | Nearly the same as ranges, but the cache belongs to a connection, so a pool of twenty connections jumps between twenty ranges |
| Two databases, one with odd and one with even numbers | Lives through the loss of one. Adding a third means renumbering |
| **Ranges held in the memory of each node, the next one fetched early** | A restart throws away what is left; no order across nodes |

## Decision
A node takes a range with one statement and counts inside it with an atomic increment. When a fifth is left, it fetches the next range in the background.
The size follows the demand: a range should last about 15 seconds. If it lasted less than half of that, the next is twice as large (up to one million);
if more than twice, half as large (down to one thousand).

## Consequences
- The number of database updates is bounded by the time, not by the traffic: about one every 15 seconds for each node and series once the size has settled.
- A short outage is invisible: the rest of the range and the spare are still there.
- A crash leaves a gap of at most two ranges.
- The numbers show how much business there is: order 1000 on Monday and 1400 on Tuesday. Use a public code (decision 0007) where that matters.

## When to choose differently
**Invoice numbers without a gap**, as tax law demands in some countries, must not come from here. They have to be assigned in the same transaction that stores the
invoice, one after the other, from a counter row that stays locked until the commit; the low throughput is the price of having no gaps.
