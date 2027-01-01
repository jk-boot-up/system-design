# Capacity and performance

## From hotels to requests

| Step | Arithmetic | Result |
|---|---|---|
| Rooms | 20,000 hotels × 150 | 3,000,000 |
| Occupied each night | × 70 % | 2,100,000 |
| Bookings a day | ÷ 3 nights per stay | 700,000 |
| Bookings a second | ÷ 86,400 | 8.1; at the peak, five times that: 40 |
| Searches a second | 100 per booking | 810; at the peak 4,050 |
| Changes of a night | 40 bookings × 3 nights × 2 (held, then sold) | 240 a second at the peak |
| Values read by search | 4,050 × 90 (30 room types × 3 nights) | 364,500 a second |

Two conclusions. Writing is small enough for one PostgreSQL. Reading is not, unless most of it is answered by memory: hence the cache.

## Storage

| Data | Arithmetic | Size |
|---|---|---|
| Nights | 20,000 × 5 types × 365 × 100 bytes ÷ 0.7 | 5.2 GB, plus 1.1 GB for the key |
| Reservations | 255.5 million a year × 400 bytes | 102 GB a year |
| Cache, if every night of the next 180 days is asked for | 18 million × about 100 bytes in Redis | 1.8 GB |
| Outbox, kept for 7 days | 700,000 × 1.1 × 7 × 500 bytes | 2.7 GB |

The nights, which are needed all day, fit into the memory of one ordinary server. Reservations grow, but old ones are rarely read.

## Bandwidth

A search answer with 30 offers is about 6 kB. At the peak: 4,050 × 6 kB = 24 MB a second, or 195 Mbit/s before compression. Between the nodes and Redis: 364,500 values × about 40 bytes with the keys = 15 MB a second.

## Machines

Measured here: 1,252 searches a second on two nodes, so 626 per node, on a shared laptop. For 4,050 searches: 4,050 ÷ 626 = 6.5, so 7 pods, and 10 with a zone lost. The manifests allow 3 to 12.
For bookings, the two nodes reached 190 a second with every step; 40 are needed. One PostgreSQL primary and its standby are enough.

## Measured on this computer

One run of `./run.sh load` on an Apple M2 with 8 GB; Docker had 4 processors and 4 GB, and the load generator ran on the same computer. Method and details: [results](../tests/performance/results.md).

| Part | Requests a second | p50 | p95 | p99 |
|---|---|---|---|---|
| Searching only | 1,252 | 19.6 ms | 59.3 ms | 97.7 ms |
| Booking, 20 room types and 100 nights: hold | 190 | 53.0 ms | 138.2 ms | 184.2 ms |
| … the payment that follows | 190 | 79.3 ms | 195.4 ms | 249.1 ms |
| Booking, everybody wants the same two nights: hold | 166 | 70.5 ms | 195.9 ms | 331.6 ms |
| … the payment that follows | 166 | 90.9 ms | 222.8 ms | 332.3 ms |
| Usual mix: search | 1,020 | 19.8 ms | 68.2 ms | 139.4 ms |
| Usual mix: hold | 20 | 67.0 ms | 144.9 ms | 208.2 ms |
| Usual mix: pay | 20 | 87.4 ms | 166.1 ms | 211.7 ms |

The same race inside one node, 3,000 attempts for the same three nights, 8 at a time:

| Strategy | Rooms | Attempts a second | p50 | p99 | Retries | Promised |
|---|---|---|---|---|---|---|
| Pessimistic | plenty | 911 | 4.1 ms | 53.6 ms | 0 | 3,000 |
| Optimistic | plenty | 1,145 | 0.8 ms | 163.4 ms | 1,106 | 3,000 |
| Conditional | plenty | 2,180 | 2.8 ms | 14.5 ms | 0 | 3,000 |
| Pessimistic | 100 | 6,493 | 1.2 ms | 5.2 ms | 0 | 100 |
| Optimistic | 100 | 13,888 | 0.2 ms | 5.2 ms | 50 | 100 |
| Conditional | 100 | 10,714 | 0.6 ms | 5.2 ms | 0 | 100 |

One run, always in this order, so the pessimistic strategy went first on colder code; and runs of one to three seconds vary. Read the table for the shape: the optimistic strategy repeated 1,106 of its tries and has the longest tail, and the conditional
update needs no repetition. A comparison to a few percent would need many runs in changing order.

**Against the goals** of the [specification](SPEC.md): search stays below 200 ms at p99 in both parts. Hold stays below 300 ms when bookings are spread (184 ms), and misses it with 32 guests on the same two nights (332 ms). That part sends bookings at four times
the expected peak of the whole platform to a single night of a single room type.

## The bottleneck

Not where one would look first. Putting every booking on the same two nights lowers the rate only from 190 to 166 a second. The row lock is held for one round trip and a commit, and the rest of a booking happens outside it. What takes the time is the
sum of two requests, three commits and a payment written to disk, all on one shared processor; the parts were not measured separately.

The laboratory shows how far the row itself goes: 2,180 stays of three nights a second on one node, one after the other on the same rows. In production, the round trip between node and database would be longer, and the lock with it: with 1 ms for
the round trip and 1 ms for the commit, about 500 a second per night. That is arithmetic, not a measurement.

## At ten times the size

4,000 → 40,000 searches and 40 → 400 bookings a second.

- **Search** grows first. More nodes, and Redis split by key over several servers; each night is one key, so they spread by themselves. Search becomes its own service with its own release.
- **PostgreSQL** takes 2,400 small changes a second. One primary still does this, with fast disks; the log is written once per commit, and group commit helps when many arrive together. Reports move to a standby.
- **Connections**: a pooler in front, because 65 nodes (40,500 ÷ 626) × 10 would be 650.

## At a hundred times

- 4,000 bookings a second and 24,000 changed nights a second. Split by `hotel_id`: 16 parts carry 250 bookings each. No transaction crosses a border.
- "My reservations" is answered by a table from guest to reservation, split by guest and filled from the events.
- Cities are searched in an index that is fed by the events; the counters of the first page are still read from Redis.
- One night in one hotel is **not** faster than before. It does not have to be: a hotel has at most some hundreds of rooms of one type, and once a night is full, the condition is false before any lock is taken: a refusal waits for nobody.

## What was not measured

The size of production tables, a network between the parts, and hours of load. The load generator ran on the same processor as the system. The numbers show proportions, such as one hot night against many, better than they show a limit.
