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

@@MEASURED@@
