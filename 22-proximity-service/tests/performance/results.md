# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25; PostgreSQL 18.7 with PostGIS; Redis 8.4; 2 January 2027. The Mac was in low power mode and short of memory, so a quiet computer will be faster, above all at the slow end.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md).

## Searches

`./run.sh load`. Two nodes, 200,000 places, 32 callers in a closed loop: each asks again when it has its answer. The circles have a radius of 300 to 3,000 m; 7 of 10 lie in the dense city. 40 seconds of warm-up, then 25 seconds are measured.
The load program runs in Docker beside the nodes and takes processor time from them.

| Searches | a second | Errors | p50 | p95 | p99 | Longest |
|---:|---:|---:|---:|---:|---:|---:|
| 63,843 | 2,552 | 0 | 8.4 ms | 35.7 ms | 76.0 ms | 247.9 ms |

This is the time that the caller sees, with both nodes as busy as they can be. During the whole run, warm-up included, each node gave Redis up for a second about 30 times, because three answers in a row took longer than 100 ms. The names then came from PostgreSQL.

What the same test gave before three mistakes were corrected, in this order:

| State | Searches a second | p95 |
|---|---:|---:|
| One slow answer of Redis was enough to send a whole second of searches to PostgreSQL, and each write to the cache opened a new connection | 126 | 1,466 ms |
| Both corrected | 540 and 624 | 334 and 330 ms |
| Node 1 also gets memory for the three indexes of the cell explorer. Before, it stopped 116 times for a full garbage collection in one run, for 33 seconds together | 2,552 | 35.7 ms |

The warm-up was 20 seconds in the first run and in the run with 540, and 40 seconds in the others, so a part of the last steps belongs to that. In all runs before the last one, `docker stats` was watching as well, which takes processor time too: with node 1 still short of memory, the same test gave 898 searches a second without it and 646 with it.

## Friends

Two nodes, groups of 11 people who are all friends of each other, each phone says a new position once a second. Measured for 25 seconds, from the send of one phone to the receipt of the other.

| Phones | Positions a second | Sights a second | Sights that arrived | Connections lost | p50 | p95 | p99 | Longest |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 990 | 970 | 9,697 | 99.9 % | 0 | 0.6 ms | 4.2 ms | 14.9 ms | 63.4 ms |
| 1,892 | 1,854 | 16,411 | 88.5 % | 0 | 7.6 ms | 522.6 ms | 963.2 ms | 1,231.4 ms |

A phone that is behind gets the newest position and not each one in between, so a share below 100 % is not an error. It does show that 1,892 phones with one position a second are more than two nodes on this computer can take.

## Memory

| Container | Highest use, files included | Limit |
|---|---:|---:|
| places-1, with the three indexes of the cell explorer | 424 MiB | 512 MiB |
| places-2 | 339 MiB | 384 MiB |
| friends-1, friends-2 | 316 MiB each | 352 MiB |
| PostgreSQL | 320 MiB, of it 97 MiB its own and the rest files in the cache | 320 MiB |
| Redis | 36 MiB | 80 MiB |

No container was restarted and none ran out of memory.

## The indexes alone

`./gradlew bench` in `services/places-service`: one thread, no network, the same 200,000 places and the same 400 questions for each index (10 for the scan). "CPU" is the processor time of one search on average.

### Building and moving

| Index | build ms | bytes per place beside the point itself | moves per second |
|---|---:|---:|---:|
| scan | 23 | 92 | 2,622,150 |
| geohash | 68 | 82 | 1,066,325 |
| quadtree | 71 | 77 | 853,761 |
| cells | 124 | 82 | 669,137 |

A point itself takes 40 bytes more.

### All within a radius, best 20 returned

| Question | Index | matched | cells opened | points checked | checked per match | CPU µs | p50 µs | p99 µs |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| dense city, 500 m | scan | 308.3 | 1.0 | 200000 | 648.7 | 13136.5 | 13219.9 | 13593.4 |
| dense city, 500 m | geohash | 400.6 | 5.5 | 1368 | 3.4 | 73.8 | 72.1 | 154.3 |
| dense city, 500 m | quadtree | 400.6 | 54.3 | 663 | 1.7 | 68.4 | 72.5 | 120.0 |
| dense city, 500 m | cells | 400.6 | 5.7 | 661 | 1.6 | 84.1 | 83.7 | 140.0 |
| dense city, 2 km | scan | 4879.7 | 1.0 | 200000 | 41.0 | 13213.6 | 13315.6 | 14393.6 |
| dense city, 2 km | geohash | 6167.8 | 3.9 | 24833 | 4.0 | 1119.3 | 1108.9 | 2261.9 |
| dense city, 2 km | quadtree | 6167.8 | 396.2 | 7068 | 1.1 | 544.1 | 564.1 | 942.7 |
| dense city, 2 km | cells | 6167.8 | 5.7 | 9887 | 1.6 | 535.1 | 528.5 | 1078.5 |
| dense city, 10 km | scan | 63375.0 | 1.0 | 200000 | 3.2 | 14680.1 | 15221.5 | 16987.9 |
| dense city, 10 km | geohash | 69035.9 | 4.0 | 78636 | 1.1 | 3977.6 | 4004.5 | 5352.1 |
| dense city, 10 km | quadtree | 69035.9 | 3585.1 | 70171 | 1.0 | 4346.0 | 4556.2 | 5238.3 |
| dense city, 10 km | cells | 69035.9 | 5.3 | 75625 | 1.1 | 3860.5 | 3908.4 | 6458.0 |
| town, 2 km | scan | 259.1 | 1.0 | 200000 | 771.9 | 13058.8 | 13041.8 | 13447.5 |
| town, 2 km | geohash | 323.3 | 3.5 | 1623 | 5.0 | 77.8 | 76.6 | 156.5 |
| town, 2 km | quadtree | 323.3 | 47.0 | 557 | 1.7 | 56.6 | 59.1 | 100.1 |
| town, 2 km | cells | 323.3 | 5.7 | 536 | 1.7 | 63.2 | 62.8 | 99.6 |
| desert, 10 km | scan | 0.3 | 1.0 | 200000 | – | 13154.4 | 13139.7 | 13273.2 |
| desert, 10 km | geohash | 0.2 | 3.1 | 1 | – | 2.0 | 1.8 | 2.3 |
| desert, 10 km | quadtree | 0.2 | 6.9 | 51 | – | 3.3 | 3.3 | 6.0 |
| desert, 10 km | cells | 0.2 | 5.8 | 0 | – | 26.1 | 25.3 | 37.0 |
| 180th meridian, 2 km | scan | 237.2 | 1.0 | 200000 | 843.2 | 11944.4 | 11928.8 | 12407.3 |
| 180th meridian, 2 km | geohash | 306.3 | 3.2 | 1561 | 5.1 | 75.5 | 76.7 | 155.2 |
| 180th meridian, 2 km | quadtree | 306.3 | 46.0 | 554 | 1.8 | 53.3 | 53.8 | 97.7 |
| 180th meridian, 2 km | cells | 306.3 | 5.8 | 511 | 1.7 | 61.5 | 60.5 | 102.6 |
| near the pole, 2 km | scan | 2.2 | 1.0 | 200000 | 90909.1 | 13163.9 | 13051.5 | 14495.9 |
| near the pole, 2 km | geohash | 2.4 | 1.5 | 759 | 314.1 | 32.2 | 7.4 | 24.0 |
| near the pole, 2 km | quadtree | 2.4 | 9.3 | 97 | 40.3 | 6.9 | 6.5 | 18.8 |
| near the pole, 2 km | cells | 2.4 | 5.8 | 4 | 1.7 | 29.9 | 29.1 | 47.2 |

### The 20 nearest, at most 50 km away

| Question | Index | matched | cells opened | points checked | checked per match | CPU µs | p50 µs | p99 µs |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| Velmora | scan | 36.3 | 2.1 | 420000 | 11570.2 | 26941.3 | 25952.2 | 64230.5 |
| Velmora | geohash | 41.8 | 8.5 | 377 | 9.0 | 25.1 | 21.2 | 95.5 |
| Velmora | quadtree | 105.0 | 22.1 | 105 | 1.0 | 21.4 | 20.5 | 37.6 |
| Velmora | cells | 41.8 | 10.6 | 83 | 2.0 | 67.1 | 68.5 | 180.9 |
| Tarnwick | scan | 37.8 | 4.2 | 840000 | 22222.2 | 53905.7 | 52693.5 | 89436.2 |
| Tarnwick | geohash | 46.8 | 13.7 | 811 | 17.3 | 45.1 | 39.5 | 235.5 |
| Tarnwick | quadtree | 104.5 | 20.3 | 105 | 1.0 | 17.2 | 16.6 | 29.3 |
| Tarnwick | cells | 46.8 | 23.5 | 106 | 2.3 | 127.2 | 125.6 | 206.3 |
| Sahl Desert | scan | 5.5 | 10.0 | 2000000 | 363636.4 | 131548.4 | 132068.9 | 132459.5 |
| Sahl Desert | geohash | 4.4 | 31.2 | 53 | 12.1 | 20.8 | 20.4 | 27.2 |
| Sahl Desert | quadtree | 4.4 | 7.9 | 73 | 16.5 | 6.0 | 5.2 | 11.0 |
| Sahl Desert | cells | 4.4 | 58.3 | 10 | 2.2 | 270.2 | 268.0 | 359.3 |
| Lantern Reach | scan | 50.8 | 4.5 | 900000 | 17716.5 | 53818.6 | 48286.7 | 83875.1 |
| Lantern Reach | geohash | 45.0 | 13.0 | 783 | 17.4 | 41.9 | 39.0 | 100.0 |
| Lantern Reach | quadtree | 110.0 | 20.6 | 110 | 1.0 | 16.1 | 15.5 | 32.8 |
| Lantern Reach | cells | 45.0 | 23.5 | 98 | 2.2 | 123.8 | 122.8 | 203.7 |
| Frostholm | scan | 50.7 | 7.8 | 1560000 | 30769.2 | 99359.5 | 100675.0 | 125228.4 |
| Frostholm | geohash | 42.2 | 14.2 | 56681 | 1342.9 | 2413.4 | 55.5 | 20944.9 |
| Frostholm | quadtree | 186.2 | 13.9 | 207 | 1.1 | 24.0 | 21.9 | 95.9 |
| Frostholm | cells | 42.2 | 44.6 | 90 | 2.1 | 224.2 | 219.0 | 317.6 |

### Dials: dense city, 2 km

| Setting | cells opened | points checked | checked per match | CPU µs |
|---|---:|---:|---:|---:|
| cells, at most 6 per cover | 3.4 | 13430 | 2.2 | 701.8 |
| cells, at most 8 per cover | 3.9 | 12753 | 2.1 | 673.9 |
| cells, at most 16 per cover | 5.7 | 9887 | 1.6 | 562.0 |
| cells, at most 32 per cover | 9.1 | 8395 | 1.4 | 515.3 |
| cells, at most 64 per cover | 13.4 | 7530 | 1.2 | 514.7 |
| quadtree, 16 points per leaf | 1319.1 | 6629 | 1.1 | 802.0 |
| quadtree, 64 points per leaf | 384.1 | 7091 | 1.1 | 563.3 |
| quadtree, 256 points per leaf | 124.0 | 8078 | 1.3 | 548.3 |

### Keys for a cache of search results

100,000 searches with a radius of 2 km in the dense city.

| Key | different keys | hit rate | area to fetch, compared with the circle |
|---|---:|---:|---:|
| exact position | 100,000 | 0.0 % | 1.00× |
| rounded to 4 decimals | 97,345 | 2.7 % | 1.01× |
| cell of level 16 | 17,048 | 83.0 % | 1.20× |
| cell of level 14 | 1,853 | 98.1 % | 1.92× |
| cell of level 12 | 165 | 99.8 % | 6.49× |

## The same questions to PostgreSQL

`./gradlew bench -PjdbcUrl=jdbc:postgresql://localhost:21232/places` with the stack running: one connection from the Mac into Docker, whose way is part of each time. 300 questions each, 60 for the circle of 10 km.

| Index | build ms | size on disk MB |
|---|---:|---:|
| GiST on geography | 1392 | 14.5 |
| B-tree on (lat, lng) | 229 | 6.0 |
| B-tree on geohash text | 134 | 6.0 |

| Question | Way | matched | p50 µs | p99 µs |
|---|---|---:|---:|---:|
| dense city, 500 m | GiST, ST_DWithin | 399.9 | 3112 | 5275 |
| dense city, 500 m | B-tree on (lat, lng), box | 399.9 | 1513 | 3575 |
| dense city, 500 m | B-tree on geohash, 9 prefixes | 399.9 | 3027 | 6320 |
| dense city, 2 km | GiST, ST_DWithin | 6139.8 | 17603 | 32293 |
| dense city, 2 km | B-tree on (lat, lng), box | 6139.8 | 10855 | 21566 |
| dense city, 2 km | B-tree on geohash, 9 prefixes | 6139.8 | 33801 | 52599 |
| dense city, 10 km | GiST, ST_DWithin | 67640.3 | 125447 | 245296 |
| dense city, 10 km | B-tree on (lat, lng), box | 67640.3 | 81360 | 96162 |
| dense city, 10 km | B-tree on geohash, 9 prefixes | 67640.3 | 76090 | 96419 |
| desert, 10 km | GiST, ST_DWithin | 0.2 | 1633 | 2941 |
| desert, 10 km | B-tree on (lat, lng), box | 0.2 | 444 | 1133 |
| desert, 10 km | B-tree on geohash, 9 prefixes | 0.2 | 602 | 1516 |

All three ways found exactly the places that the cell index found.
