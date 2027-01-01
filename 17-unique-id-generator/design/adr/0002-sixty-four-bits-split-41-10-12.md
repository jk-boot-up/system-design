# 0002 Sixty-four bits, split 41 / 10 / 12

## Context
The identifier is the primary key of large tables and is repeated in every foreign key and every index. It has to be created on many machines, and "newest
first" should be a walk along the primary key.

## Options
| Option | What it costs |
|---|---|
| 128-bit UUID | 8 more bytes in every key, foreign key and index entry. At one billion rows with the key in the table, in its primary key index and in three other places: 5 × 8 bytes × 10⁹ = 40 GB |
| 64 bits: 41 time, 10 worker, 12 sequence | 69.7 years, 1024 processes, 4096 a millisecond each |
| 64 bits: 39 time in units of 10 ms, 16 worker, 8 sequence | 174 years and 65,536 processes, but only 25,600 identifiers a second for each, and an order that is ten times coarser |
| 53 bits, exact in a JavaScript number | 11 bits fewer: for instance 41 time, 5 worker, 7 sequence, so 32 processes with 128 a millisecond |

## Decision
41 / 10 / 12, sign bit zero, counting from 2026-01-01. The arithmetic: 2⁴¹ ms = 2,199,023,255,552 ms = 69.7 years, so the last identifier falls on
7 September 2095. 2¹² per millisecond is 4,096,000 a second for one node and 4.19 thousand million a second for all 1024.

In JSON the identifier is text, because JavaScript rounds whole numbers above 2⁵³.

## Consequences
- The size of the fleet is limited to 1024 processes that are alive or died within the last minute.
- The identifier tells its time and, from two of them, something about the traffic. Decision 0007 deals with that.
- Order is exact inside one node. Between nodes it is as good as their clocks agree.
- In a fresh millisecond the sequence starts at a value from 0 to 63 instead of 0. Otherwise, at a low rate, every identifier would end in twelve zero bits
  and "identifier modulo 16" would send every row to the same shard. It costs at most 63 of 4096 values.

## When to choose differently
Take 128 bits when clients create identifiers themselves (offline, in a browser, in thousands of functions), when databases of different companies will be
merged, or when 8 bytes a key do not matter. Take fewer worker bits and more sequence bits if there will never be more than, say, 64 processes.
