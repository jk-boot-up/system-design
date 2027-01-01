# One thread owns the books

## Context

An order book looks like a data structure with many writers: thousands of members send orders at the same moment. But the rules of a market say that orders of
one instrument are handled one after the other. Whoever is first gets the trade. So the work on one book cannot be done in parallel, however many processors
there are. The question is only how to line the orders up.

Risk checks make it stricter. An account has one amount of money for all instruments, so orders in *different* books also depend on each other.

## Options

| Option | What it costs |
|---|---|
| A lock around each book | Threads wait for each other, the processor moves the lock from core to core, and the order of arrival becomes the order in which the lock happens to be won. A replay needs that order, so it has to be written down anyway. Money that is shared by books needs a second lock and a fixed order of taking locks |
| Lock-free structures in the book | Very hard to prove. A trade changes two orders, a price level, two accounts and two totals; no single compare-and-swap covers that |
| Database rows with transactions | Correct and well understood, but each order costs at least one round trip and one log flush: at 1 ms each, 1,000 orders a second for a busy book |
| **One thread for everything, fed by a ring** | One slow command delays all others. One core is the limit for everything that shares money |

## Decision

One thread, called `engine`, takes commands from a ring, gives each a sequence number, and applies it to books, accounts and the memory of repeated orders. No other
thread ever reads or writes those structures.

The benchmark `./run.sh bench` applies the same million commands in several ways on this machine:

| One million commands, 2,000 accounts | Commands a second | For each |
|---|---|---|
| **Flat arrays, one thread** | 6,265,918 | 160 ns |
| Flat arrays, one thread behind the ring, 1 writer | 5,305,536 | 188 ns |
| Flat arrays, one thread behind the ring, 4 writers | 3,335,552 | 300 ns |
| Flat arrays, one lock, 1 thread | 5,550,908 | 180 ns |
| Flat arrays, one lock, 4 threads | 3,230,599 | 310 ns |
| JDK collections, one thread | 1,152,401 | 868 ns |

Each line is the best of six rounds. An earlier run beside many other programs gave about a quarter of these rates, so they describe a quiet laptop. Two things can be read from the table.

First, four threads with a lock did less than one thread with the same lock: only one of them can work at a time, and the lock moves between the cores. More
threads buy nothing here. Secondly, a lock that nobody fights for is nearly free, and the ring is not faster than such a lock. **Speed of the core is therefore not the reason for the ring.**
The reasons are that the order of arrival is a visible number, that a slow disk or socket never holds the books, and that the core needs no thought about threads.

## Consequences

- The class `MatchingEngine` has no synchronisation at all, and can be read from top to bottom.
- It is deterministic, which gives recovery, the standby and the property tests for nothing.
- Everything slow had to leave the thread: disk, sockets, logs and snapshots each have their own place.
- The limit is one core: about 6.3 million commands a second here, measured alone, for all instruments together. The disk and the network reach their limits long before.

## When to choose differently

When one core is not enough for all instruments, cut the exchange by instrument: each group gets its own sequencer, journal and standby. That works as soon as money
no longer has to be checked across groups, for example when each member gets a share of its limit in every group and moves it on request. When orders are rare and each one
is large, such as in an auction once a day, a database transaction is simpler and good enough.
