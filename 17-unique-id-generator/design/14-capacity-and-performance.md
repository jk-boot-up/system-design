# Capacity and performance

Numbers under "arithmetic" are calculated. Numbers under "measured" come from this computer, and [results](../tests/performance/results.md) has the commands and the conditions.

## Arithmetic

**How many identifiers?** Assume 100 million users who cause 50 new objects a day each.

| Question | Calculation | Result |
|---|---|---|
| Identifiers a day | 100,000,000 × 50 | 5 billion |
| On average | 5,000,000,000 ÷ 86,400 s | 57,900 a second |
| At the peak | 57,900 × 5 | 290,000 a second |
| Calls, in batches of 100 | 290,000 ÷ 100 | 2,900 a second |

**What can the layout give?** 4,096 in a millisecond are 4.1 million a second for one node. The peak needs 290,000, which is 7 % of a single node. So three nodes are there for safety, one in each zone, and not for speed.

**How long does it last?** 41 bits of milliseconds are 2⁴¹ ÷ (1,000 × 86,400 × 365.25) = 69.7 years, counted from 1 January 2026.

**What does the database do?** Each node renews its window every ten seconds: 3 nodes are 0.3 writes a second, and 1,024 processes are 102. The number of identifiers does not appear in this calculation, and that is the point of the design.

**How much is an identifier?** In a table with a billion rows, 8 bytes more for a key are 8 GB, and again in each index and each foreign key. That is the price of 128 bits against 64.

**What does a dead node cost?** Its worker number stays reserved until the window ends, at most 60 s. With 1,024 numbers, a fleet of 500 processes can be replaced completely within one minute, because 524 are free.

## Measured: the service

Two nodes, 32 callers in a closed loop, 12 seconds each, load program and nodes on the same four processors:

| | Calls a second | Identifiers a second | p50 | p95 | p99 | Calls a second in four runs |
|---|---:|---:|---:|---:|---:|---|
| Snowflake, one in a call | 9,207 | 9,207 | 1.87 ms | 10.58 ms | 19.41 ms | 9,207 to 16,866 |
| Snowflake, 100 in a call | 12,999 | 1,299,929 | 1.75 ms | 5.52 ms | 13.09 ms | 12,999 to 16,312 |
| Snowflake, 1,000 in a call | 7,448 | 7,448,140 | 3.11 ms | 10.80 ms | 18.75 ms | 6,866 to 7,670 |
| UUID version 7, 100 in a call | 14,532 | 1,453,218 | 1.71 ms | 4.72 ms | 10.39 ms | 13,039 to 14,640 |
| Number series, 100 in a call | 17,291 | 1,729,070 | 1.44 ms | 4.25 ms | 8.62 ms | 12,928 to 17,291 |

**Ask for many at once.** One call for 1,000 costs about twice the time of a call for one, so the same computer gives 800 times as many identifiers. Nearly all the work is HTTP and text, and hardly any is counting.

**No trip to the database.** PostgreSQL used 3.8 s of processor time in the whole run, the two nodes 79 s each. The 99th percentile of 13 ms is above the target of 5 ms. On this computer the nodes, the load program and everything else wait for four processors; whether the target holds on machines of their own was not measured.

**The load program is half of the cost.** With plain connections instead of Java's HTTP client, the same 32 callers got 32,000 to 42,000 single identifiers a second.

## Measured: the core alone

| One thread unless it says more | Time for one |
|---|---:|
| Snowflake, with a clock that never makes it wait | 40 ns |
| Snowflake, with the real clock | 244 ns: the limit of 4,096 in a millisecond |
| Snowflake, four threads on the same node object | 844 ns for each thread, so 4.7 million a second together |
| UUID version 7 | 187 ns |
| UUID version 7, in a batch of 100 | 80 ns |
| UUID version 4 of the JDK | 214 ns |
| Public code | 1,872 ns |

Two things are worth noticing. With the real clock the generator is exactly as fast as its layout allows: 1 ms ÷ 4,096 = 244 ns. And four threads on one number are *slower* together than one thread alone, because they all change the same memory and disturb each other. It does not matter here, since even 4.7 million a second are more than the
layout gives. If it did, each thread would need a worker number of its own.

## Measured: what the key does to a database

Two million rows for each kind of key, a cache of 32 MB, PostgreSQL 18.7:

| Kind of key | Time | Index | Leaf pages filled | Write-ahead log | Index pages read back | Rows a second in the last tenth | Index and table pages for the 1,000 newest rows |
|---|---:|---:|---:|---:|---:|---:|---:|
| Number series, one node | 14.7 s | 42.9 MB | 90.0 % | 250 MB | 1 | 164,446 | 7 + 11 |
| Number series, eight nodes | 15.2 s | 72.5 MB | 53.3 % | 274 MB | 1 | 112,830 | 28 + 11 |
| Snowflake, eight nodes | 14.2 s | 59.5 MB | 64.9 % | 262 MB | 1 | 127,866 | 11 + 11 |
| Random 64-bit number | 19.4 s | 57.9 MB | 66.7 % | 340 MB | 206,810 | 68,520 | 2,794 + 11 |
| UUID version 7, eight nodes | 16.2 s | 84.2 MB | 64.4 % | 302 MB | 1 | 112,742 | 14 + 13 |
| UUID version 4 | 24.0 s | 76.6 MB | 70.7 % | 409 MB | 448,991 | 61,507 | 2,818 + 13 |

Random keys were about half as fast at the end as ordered ones, and that is with a small table on a fast disk. The gap grows with the table: every insert reads a page that has left the cache. [Decision 0008](adr/0008-ordered-keys-for-large-tables.md) has the consequences, and also what did *not* turn out as expected.

## What limits it

1. **Callers that ask for one at a time.** The network trip is a thousand times longer than the work.
2. **The processor**, for reading and writing text.
3. **The layout**, at 4.1 million a second for each node. Nothing here came near it except the calls for 1,000, which reached 91 % of what two nodes may give.
4. Not the database, as long as it answers once in a minute.

## Ten times and a hundred times as much

| | Today | Ten times | A hundred times |
|---|---|---|---|
| Identifiers a second | 290,000 | 2,900,000 | 29,000,000 |
| How callers get them | batches of 100 over HTTP | the same | a library inside the caller, no network at all |
| Processes that count | 3 | 6 to 12 | up to 1,024 |
| Writes to the database | 0.3 a second | 1.2 a second | up to 102 a second |
| What becomes scarce | nothing | the processor for HTTP | worker numbers |

**Several regions.** Two of the ten worker bits name the region, which leaves 256 numbers for each of four. Each region has its own table, so no renewal crosses an ocean. The price: the order between regions is only as good as the agreement of their clocks. This cannot be run on one computer, because it needs distance.

**More than 1,024 processes.** Move bits from the counter to the worker: 12 worker bits and 10 counter bits give 4,096 processes with 1,024 in a millisecond each. That has to be decided before the first identifier is written, because old and new ones must not overlap.
