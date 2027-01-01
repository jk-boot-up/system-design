# 0002 One counter for all fencing tokens, shown to the store on the read as well

## Context

No lease can stop a client that is frozen between its last check and its write. When it wakes up, the lock belongs to somebody else and the write
still arrives. Only the store that receives the write can refuse it, and it needs something to compare. That is the fencing token: a number that is
larger for every later holder of the same lock.

## Options

| Option | Good | Cost |
|---|---|---|
| No token, a longer lease | Nothing to change in the store | Only makes the accident rarer. A lease of 60 seconds loses to a pause of 61, and a crashed holder blocks everybody for a minute |
| A counter per lock | Small numbers | Must be remembered for every name ever used. With a new lock name per order, a million orders a day at about 60 bytes each is 22 GB a year of counters in memory on every node |
| The position in the Raft log | Free | Works, but ties the interface to the log, and one entry can grant several locks when a session ends, so numbers repeat across locks |
| **One counter in the replicated table** | 8 bytes in all; a free lock takes no memory | Numbers of one lock have gaps; clients must not count on "plus one" |

And where the token is compared:

| Option | Result, as tests show |
|---|---|
| Only on the write | The old holder can write after the new holder has read and before it writes. The store accepts both, and the first update is lost (`theNewHolderMustShowItsTokenAlreadyWhenItReads`) |
| **On the read that prepares a write, and on the write** | The read raises the fence, so the old holder is shut out before the new one starts to think |

## Decision

One 64-bit counter lives in the lock table and in its snapshots. Every grant takes the next number. The store keeps the highest token per row; the
client calls `claim` (read and raise) before it computes, and `write` with the same token after.

## Consequences

- The comparison is one condition in an `update`, `fence <= ?`. The demo runs with and without it: 150 pieces in stock, or 180.
- A store that cannot compare, such as a mail server or a printer, cannot be fenced. For those the lock is only a strong hint.
- At a million grants a second, the counter would last 292,000 years.

## When to choose differently

If the store has its own version check on each row, and every writer uses it, that check alone already prevents lost updates. The lock then saves
wasted work, and a token adds nothing.
