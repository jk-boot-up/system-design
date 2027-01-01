# Decision records

| Record | In one sentence |
|---|---|
| [0001 Reserve time, not only a worker number](0001-reserve-time-not-only-a-worker-number.md) | Wrong clocks and frozen processes may stop a node, but cannot create a duplicate |
| [0002 Sixty-four bits, split 41 / 10 / 12](0002-sixty-four-bits-split-41-10-12.md) | Half the size of a UUID in every index, for a small amount of coordination |
| [0003 Count on when the clock goes back](0003-count-on-when-the-clock-goes-back.md) | One rule, with a budget of 50 ms, for steps back and for bursts |
| [0004 PostgreSQL keeps the leases](0004-postgresql-keeps-the-leases.md) | A few writes a minute that must never be forgotten |
| [0005 Number series from two ranges](0005-number-series-from-two-ranges.md) | Short numbers without waiting, with gaps |
| [0006 UUID version 7 with a counter](0006-uuid-version-7-with-a-counter.md) | Order inside a process, 62 random bits between processes |
| [0007 Public codes by keyed permutation](0007-public-codes-by-keyed-permutation.md) | Hide time and neighbours without a table |
| [0008 Ordered keys for large tables](0008-ordered-keys-for-large-tables.md) | What random keys cost in PostgreSQL, measured |
