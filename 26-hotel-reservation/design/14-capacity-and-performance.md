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

@NODES@

## Measured on this computer

@MEASURE@

## The bottleneck

@BOTTLENECK@

## At ten times the size

4,000 → 40,000 searches and 40 → 400 bookings a second.

- **Search** grows first. More nodes, and Redis split by key over several servers; each night is one key, so they spread by themselves. Search becomes its own service with its own release.
- **PostgreSQL** takes 2,400 small changes a second. One primary still does this, with fast disks; the log is written once per commit, and group commit helps when many arrive together. Reports move to a standby.
- **Connections**: a pooler in front, because 60 nodes × 10 would be 600.

## At a hundred times

- 4,000 bookings a second and 24,000 changed nights a second. Split by `hotel_id`: 16 parts carry 250 bookings each. No transaction crosses a border.
- "My reservations" is answered by a table from guest to reservation, split by guest and filled from the events.
- Cities are searched in an index that is fed by the events; the counters of the first page are still read from Redis.
- One night in one hotel is **not** faster than before. It does not have to be: a hotel has at most some hundreds of rooms of one type, and once a night is full, the condition is false before any lock is taken: a refusal waits for nobody.

## What was not measured

The size of production tables, a network between the parts, and hours of load. The load generator ran on the same processor as the system. The numbers show proportions, such as one hot night against many, better than they show a limit.
