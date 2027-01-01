# Interview guide

The question sounds small: "Design a service that gives out unique identifiers." It is a good question because the easy half takes five minutes, and the rest is about time, failure and
honesty about promises.

## Ask before you draw
| Question | Why it changes the design |
|---|---|
| How many identifiers a second, now and in five years? | One database is enough for a few thousand; do not build more than is needed |
| Must they fit into 64 bits? | Decides between Snowflake and UUID |
| Must they be ordered? Exactly, or roughly by time? | Exact order across machines needs one sequencer; rough order needs only clocks |
| May there be gaps? | "No" rules out everything that counts in memory |
| Do people read them? Do strangers see them? | Length and guessing |
| What is worse, a duplicate or an outage? | Nearly always the duplicate. Say so aloud; the design follows from it |
| Can clients make them offline? | Then no worker numbers, only random bits |

## A plan for 45 minutes
| Minutes | What |
|---|---|
| 0 – 5 | Questions; write the promises down: unique, 64 bits, roughly ordered, gaps allowed |
| 5 – 10 | Estimate |
| 10 – 15 | Compare auto-increment, ranges, UUID and Snowflake in one table; choose |
| 15 – 22 | The 64 bits, the generator, the loop with compare-and-set |
| 22 – 35 | The hard part: who owns a worker number; clocks that go back |
| 35 – 40 | Failures: database away, node frozen, restore from backup |
| 40 – 45 | Index locality, guessable identifiers, several regions |

## The estimate
Say 100 million users who each cause 50 new objects a day (messages, likes, events): 5 × 10⁹ a day, divided by 86,400 s ≈ 58,000 a second; at a peak of five times that, 290,000 a second.

- One Snowflake worker can name 4096 × 1000 = 4,096,000 a second. The layout is never the limit.
- 5 × 10⁹ a day × 365 = 1.8 × 10¹² a year. 2⁶³ = 9.2 × 10¹⁸, so the numbers themselves last; the 41 bits of time end first, after 69.7 years.
- 8 bytes more for a UUID, in the key alone: 1.8 × 10¹² × 8 = 14.6 TB a year, before indexes and copies.
- With batches of 100, the peak is 2900 calls a second. Two nodes carry that; run three, one for each zone.

## The central trade-off
**Coordination against size.** An identifier is unique for one of two reasons. Either somebody made sure that nobody else has it (a counter, a worker number, a range), or it is so long that chance
does the job (random bits). With coordination, 64 bits are enough, but something must be asked, and it can fail. Without it, nothing can fail, but it takes about 122 random bits,
and they are bad for an index unless time is put in front. Snowflake is a good compromise because it asks *rarely*: once in ten seconds instead of once for each identifier.

## Deep dives

**How do you give out worker numbers?** From a table with 1024 rows. A process takes a row that is free and renews it. Then say what is wrong with the simple version: a process can freeze between
looking at the lease and using the number. The repair is to reserve identifier *time*. The row says "worker 7 may give out times before 10:00:20", and the generator compares that with the time it writes
into the identifier. The successor begins there. Even if both run at once, their identifiers differ.

**The clock goes back by 30 ms. And by 30 seconds?** Keep the last tick and take the maximum of "last + 1" and "now". For 30 ms we count on, slightly in the future. For 30 seconds this would make
the times useless and would run into the end of the window, so we refuse and the load balancer asks another node. While the process is down, the window protects us, because it is stored outside
the process.

**What if the sequence is full?** 4096 in one millisecond. The simple version waits for the next millisecond. If time and sequence are one number, adding one carries into the milliseconds by itself, and
the same limit of 50 ms that bounds a clock step also bounds the burst.

**Why does order matter for the database?** A B-tree is sorted. New largest keys go to the last page, which is in memory. Random keys go anywhere: when the index is larger than the cache, each insert
reads a page and soon writes it back, and after a checkpoint each first change writes the whole page to the log. Say also what order does *not* do: with several nodes the pages fill to about 65 %, no better than with random keys. Our numbers are on [the capacity page](14-capacity-and-performance.md).

**Is ordered always better?** No. In a store that splits by key range, all inserts meet on one machine. There, put a hash in front, and pay when you want to read by time.

**What does "roughly ordered" mean?** Inside a node the order is exact. Two nodes differ by the difference of their clocks, usually a few milliseconds, plus at most 50 ms here. So never use
identifiers to decide which of two updates wins.

## Follow-up questions
| Question | Answer in short |
|---|---|
| Your database is away for ten minutes. | Running nodes work for 50 to 60 seconds, then Snowflake stops. If that is not enough, reserve ten minutes ahead; the price is that a crashed node's number rests for ten minutes. With 1024 numbers that is affordable |
| Why not simply reserve a day ahead? | Then a clock that is wrong by hours goes unnoticed, and 1024 crashes in a day use up all numbers |
| Why not use the network card's address as worker number? | 48 bits do not fit, cutting them down gives collisions, and virtual machines and containers copy or invent them |
| Several regions? | Two of the ten worker bits name the region, and each region has its own table for its 256 numbers. No call ever crosses an ocean |
| Can one node give a million a second? | Inside the process, yes, up to 4.1 million. Over HTTP the limit is the calls, so ask for batches |
| How do you test that it is unique? | A simulation with a seed: many nodes, few numbers, jumping clocks, lost answers, crashes. And run the same trouble against the naive design, to prove that the test can fail |
| Can we shorten them for links? | 64 bits are 11 characters in base 62 or 13 in base 32. Permute first if the time shall be hidden |
| What happens in 2095? | The time does not fit any more, and `compose` throws instead of wrapping around. Move to a new layout decades before, for instance by using the sign bit or 128 bits |
| Can we have numbers without gaps? | Only by assigning the number in the same transaction as the row, one at a time. Offer that for invoices only |
| Are two nodes with the same worker number at the same time a problem? | Not here, as long as their windows do not overlap. In the usual lease design, yes |

## Common mistakes
- Saying "clocks are synchronised, so it cannot happen". They are synchronised *because* they are wrong, and the correction is what sends them back.
- Drawing a central service that writes each identifier to a database, and then a cache in front of it.
- Forgetting the restart: the last timestamp is in memory, and gone.
- Calling UUID version 4 "bad" without saying when. In a small table, or in a hash-partitioned store, it does no harm.
- Promising gapless and ordered and fast and available in one breath.
- Treating an unguessable identifier as permission.
- Sending 64-bit numbers as JSON numbers to a browser.

## How to say it in one minute
"Each node builds identifiers from time, a worker number and a counter, so nobody is asked at the moment of creation. A small database table says which worker number is reserved up to which
identifier time. A node raises that limit before it reaches it, and its successor starts at the limit, so wrong clocks and frozen processes can stop a node but cannot create a duplicate. Small steps back
of the clock are bridged by counting on, for at most fifty milliseconds. Order inside a node is exact, between nodes as good as the clocks. The identifiers are ordered, so inserts touch only
the newest pages of a large index, which are in memory, and where strangers see them we show an encrypted form."
