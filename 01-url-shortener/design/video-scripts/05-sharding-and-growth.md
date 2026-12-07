# 5. Sharding and growth

Length: about 6 minutes (about 750 words). Checked against: [ADR 0001](../adr/0001-links-store.md), [ADR 0003](../adr/0003-read-write-split.md), [ADR 0004](../adr/0004-sharding-by-key.md), [ADR 0007](../adr/0007-click-aggregates-in-postgresql.md), [04 database](../04-database-design.md), [SPEC](../SPEC.md) sections 7, 9 and 10. Everything about sharding is design only: no sharding code exists.
Acronyms spelled out: SQL (Structured Query Language), TB (terabyte), GB (gigabyte).

## Scene 1: Opening (15 s)
**On screen:** title "Sharding and growth".
**Narration:** This video is presented by Jayasekhar Konduru. A design is only good if you know how it grows. Here is what grows first, what we would do about it, and what is not built yet.

## Scene 2: What exists today (60 s)
**On screen:** compose stack: one PostgreSQL (19432), one Redis, one Kafka. Label: "one machine, no replica, no shards".
**Narration:** Be clear about the starting point. The stack that runs today has one PostgreSQL, one Redis and one Kafka. There is no replica and there are no shards. The read only role exists, so the read path is ready to point at a replica. But the replica itself is a deployment choice, not something in the compose file.

## Scene 3: What grows first (90 s)
**On screen:** ordered list with arrows. 1. redirect-service pods: stateless, add more. 2. Redis memory: about 10 GB, then a Redis cluster. 3. Read replicas for cache misses. 4. Kafka partitions. 5. One PostgreSQL primary: about 1 to 2 TB of hot data.
**Narration:** Things grow in a clear order. First, redirect traffic. The service is stateless, so you add more copies. [pause] Next, the cache. At about ten gigabytes you move to a Redis cluster. [pause] Then cache misses reach the database. They are reads by primary key, so a read replica takes them. [pause] The click topic grows by partitions. [pause] And last, the one PostgreSQL primary, which holds the links. That limit comes at roughly one to two terabytes of hot data.

## Scene 4: Why PostgreSQL was chosen (60 s)
**On screen:** ADR 0001: "6 B rows, point lookups, unique aliases". Cassandra crossed with a note: "uniqueness needs lightweight transactions".
**Narration:** Why not start with a store that scales out by itself, like Cassandra? Because custom aliases must be unique. Stores of that kind give weak uniqueness, and you pay for it with extra machinery. PostgreSQL gives uniqueness with a primary key. The price is that sharding is manual. We accept it, because the need is years away.

## Scene 5: How we would shard (110 s)
**On screen:** INPUT: key `g8F2mtn`. Box: `hash(key) mod 2ⁿ`, n = 2 → shard 0..3. RESULT: all operations on that key go to one shard. Splitting: going from n = 2 to n = 3: four shards become eight.
**Narration:** When one primary is not enough, we shard the links table by the hash of the key. Here is the input: the key. The hash, modulo a power of two, picks the shard. [pause] Here is the result. Every operation on a link is by key. Create, redirect, delete: each touches exactly one shard. There are no queries across shards on the hot path. [pause] Using a power of two lets us split. Going from four shards to eight, each shard gives half its rows to a new one. [pause] There is one cost. Listing all links of an owner would have to ask every shard. That is why there is no owner listing today.

## Scene 6: The read and write split pays off (60 s)
**On screen:** two lanes with separate scaling arrows. WRITE LANE: url-service, 200 per second peak. READ LANE: redirect-service, 20,000 per second peak.
**Narration:** The split into two services helps here. The write lane needs two hundred creations a second at peak. The read lane needs twenty thousand. They scale on their own, and they fail on their own. The cost is a shared schema. The links table is a contract between two services, so changes to it are additive and versioned.

## Scene 7: Clicks and the next step (50 s)
**On screen:** ADR 0007: Kafka topic with two consumers: click-analytics (PostgreSQL) and a future ClickHouse sink.
**Narration:** Click counts live in their own database, and raw events stay in Kafka. If per click analysis is needed, we add a second consumer on the same topic. The topic and the message do not change. [pause] And for more than one region, the plan is region prefixed key ranges. It is written down as an extension. It is not built.

## Scene 8: Closing (20 s)
**Narration:** Grow the stateless parts by adding copies, the cache by adding memory, and the database last, by key. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
