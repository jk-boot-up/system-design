# Capacity and performance

Two kinds of numbers are in this document, and they are kept apart: **arithmetic** from assumptions, shown in full, and **measurements** made on one laptop, with everything else that runs on it.

## 1. Assumptions

| | Value |
|---|---:|
| People a day who search | 100 million, 5 times each |
| Evening peak | 3 times the average |
| Places in the world | 200 million |
| Places that change | 0.1 % a day |
| People who share with friends, connected at the same time | 10 million |
| A phone reports every | 30 s |
| Friends for each person; of these online | 400; 40 |

## 2. Places: arithmetic

| Quantity | Calculation | Result |
|---|---|---:|
| Searches, average | 500,000,000 / 86,400 | 5,787 a second |
| Searches, evening | 5,787 × 3 | 17,361 a second |
| Changes | 200,000 / 86,400 | 2.3 a second |
| Searches for each change | 5,787 / 2.3 | about 2,500 |
| Index in memory | 200,000,000 × 122 bytes (measured) | 24.4 GB; planned with 150 bytes: 30 GB |
| Answer | 20 places × about 170 bytes | 3.4 KB |
| Traffic out, evening | 17,361 × 3.4 KB | 59 MB a second |
| Keys read from the cache, evening | 17,361 × 20 | 347,000 a second, in 17,361 commands |
| Details of all places in the cache | 200,000,000 × about 200 bytes | 40 GB; the busiest 10 %: 4 GB |
| Poll of 30 nodes | 30 × 2 | 60 small queries a second |

**Shards.** 30 GB do not fit into a pod of 4 GB. Cut the cell numbers into 8 ranges with the same number of places each. The cells of level 8, about 36 km wide, are small enough as bricks: even the densest holds only a few hundred thousand
places. A circle of 2 km touches a border of a 36 km cell with a probability of about 1 − (1 − 4/36)² = 21 %, and few of these borders are borders of a shard. So nearly all searches go to one shard. With 3 copies of each shard that is
24 pods, and each gets 17,361 / 24 = 723 searches a second in the evening.

## 3. Friends: arithmetic

| Quantity | Calculation | Result |
|---|---|---:|
| Positions | 10,000,000 / 30 | 333,000 a second |
| Deliveries to phones | 333,000 × 40 | 13.3 million a second |
| Traffic to phones | 13.3 million × 170 bytes | 2.3 GB a second |
| Latest positions in Redis | 10,000,000 × about 250 bytes | 2.5 GB |
| Connections on a node, planned | 50,000 | 200 nodes |
| Deliveries on a node | 13.3 million / 200 | 66,700 a second |
| Messages from Redis to nodes | each position to at most 40 nodes | up to 13.3 million a second |

The last line is the bottleneck. With 200 nodes, the 40 online friends of a person are on about 200 × (1 − (1 − 1/200)⁴⁰) = 36 different nodes, so nearly every delivery is also a message from Redis. Placing friends on the same node would help
and does not work: friendships have no borders. What works is to send less:

| Measure | Saves |
|---|---|
| Only phones with an open map listen; assume 1 in 10 | 90 %: 1.3 million a second |
| The gate: no message without a movement; assume half stand still | half of the rest: 0.7 million, with a heartbeat every 30 s |
| Every 30 s when far away, every second only when a friend is within 1 km | depends on the city |

0.7 million messages a second over 16 shards of Redis are 44,000 for each: within what one Redis thread does.

## 4. Measured here

All numbers, with the conditions, are in [results.md](../tests/performance/results.md).

| | Measured | Compared with the plan |
|---|---:|---|
| Searches, two nodes together | 2,552 a second, no errors | The plan needs 723 a second from each of 24 pods; here a node did about 1,276 |
| Time of a search at that load | p50 8.4 ms, p99 76.0 ms | The goal of 50 ms is missed when both nodes work at their limit |
| One search in the index, dense city, 2 km | 0.54 ms of processor time | 0.08 ms for 500 m |
| Sights of friends, 990 phones | 9,697 a second, p99 14.9 ms | The goal is 500 ms |
| Sights of friends, 1,892 phones | 16,411 a second, p99 963 ms | Too much for two nodes here |

**Where the time of a search goes.** The index needs half a millisecond of it. In a recording of the busy node, 38 % of the samples of this service were in the index, above all in the corners of the cells. The rest is HTTP, reading the names from Redis and writing JSON. A faster index would
therefore help less than one would think; a shorter answer would help at once.

**PostGIS or an index of our own?** For 500 m in the dense city PostGIS needed 3.1 ms, for 2 km 17.6 ms. The index in memory needed 0.08 and 0.53 ms. A plain B-tree on latitude and longitude was faster than GiST in each of the four questions. With a few hundred searches a second, one PostgreSQL is enough and this whole service is not needed. That is the honest first answer in an interview.

**What the load test found.** The first run reached 126 searches a second. There were three reasons, and no unit test had shown any of them:

1. *A fallback that was too eager.* One answer of Redis that took longer than 100 ms sent all searches of the next second to PostgreSQL. That made everything slower, so the next answer was late as well. Now it takes three failures in a row.
2. *A new connection for each write to the cache.* A pipeline of Spring opens its own. Under load Redis could not be reached any more. Now the writes go over the shared connection and nobody waits for them.
3. *Too little memory on one node.* The cell explorer builds three indexes on node 1, about 110 MB. After that the node collected garbage almost without a pause. It looked like a slow service, and it only happened after the explorer had been used once.

## 5. Memory of a connection

The friends nodes hold many connections that do little, so what each one holds all the time counts. Three settings in `Config.java`:

- **Buffers of 2 KB and not 8 KB.** A message is one short line.
- **No compression.** It would save little on a line of 170 bytes, and each connection would need its own compressor, with about 300 KB.
- **A limit.** A node takes 1,000 phones here (`FRIENDS_MAX_CONNECTIONS`) and answers 503 to the next one before a connection is made. When a node dies, its phones try the others; without a limit they would bring those down one after the other.

The plan of 50,000 connections on a node is an assumption and was not measured here. Here, 1,892 phones that each move once a second were already too much for the processors.
