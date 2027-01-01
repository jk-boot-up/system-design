# Interview guide

"Design a service that finds nearby places. Then: nearby friends." How to spend 45 minutes on it, with answers that this repository can prove.

## Questions to ask before drawing anything

| Question | Why it matters | What we assume here |
|---|---|---|
| Do the things move? | It decides everything: an index for places, a fan-out for friends | Both cases, kept apart |
| How exact must the answer be? May a place be missing? | Allows sampling or stale copies | Exact; new places after a second or two |
| Largest radius? Limit? | A radius of 500 km is another problem | 50 km, 50 results |
| Straight distance or travel time? | Travel time needs a road graph | Straight |
| How many places, searches, changes? | One node or shards | 200 million; 500 million a day; 0.1 % a day |
| For friends: strangers too? | Channel for a person or for a cell | Friends only, 400 each, 40 online |
| May a position get lost? | Queue or pub/sub | Yes, the next one comes in 30 s |
| Who may see a position, how exactly, how long? | Storage and privacy | Two-sided consent, coarse on request, no history |

The last question is the one most candidates forget. Asking it early shows that you have built something for people.

## A plan for 45 minutes

| Minutes | What |
|---|---|
| 0–5 | Questions, and the sentence "these are two systems" |
| 5–9 | Estimate |
| 9–18 | Places: why an ordinary index fails, one good index, the search with neighbours or a cover |
| 18–25 | Where the index lives, how changes reach it, cache keys |
| 25–35 | Friends: connections, channel for each person, what is lost and who repairs it |
| 35–41 | One deep dive the interviewer picks |
| 41–45 | Failures, privacy, what changes at ten times the size |

## The estimate, aloud

- 100 million people × 5 searches = 500 million a day / 86,400 = 5,800 a second, about 17,400 in the evening (three times the average).
- 200 million places, 0.1 % changed a day = 200,000 / 86,400 = 2.3 changes a second. 2,500 reads for each write: copies are cheap, so keep copies.
- Index: 200 million × about 150 bytes = 30 GB. Fits one large node, or eight shards of 4 GB.
- Friends: 10 million connected / 30 s = 333,000 positions a second. × 40 friends online = 13.3 million deliveries. *This* is the large number of the evening; the search is small beside it.

## The core trade-off

A B-tree sorts by one value, and a map has two. With an index on latitude, "within 2 km" reads a stripe around the whole Earth. All good answers turn two dimensions into something with neighbours:

| | Geohash | Quadtree | Cells on a curve (S2, or H3 with hexagons) |
|---|---|---|---|
| Say in one sentence | Neighbours share a prefix | Split where it is crowded | A line that visits every square, so near on the line is near on the map |
| Strong | Works in any database with a text column | Adapts to density by itself | A number, even sizes, mixed levels for one circle |
| Weak | Steps of 32 in size; borders; useless at the poles | An object structure in memory; hard to shard and to store | More mathematics; use a library at work |
| Checked for each match, dense city, 2 km (measured here) | 3.5 | 1.1 | 1.5 |

Then give the decision and the reason: *cells, because the same number is the index key, the shard key and the cache key*. And the honest addition: *up to some tens of millions of places, PostGIS on one server is enough, and I would start
there*.

## Deep dives, with answers

**The circle is at the border of a cell. What now?**
The centre of our dense city is 116 m from a cell border. One cell would miss half the answer. With geohash, take cells at least as large as the radius and open the neighbours, at most 9 in all. With curve cells, compute a cover. Then compute
the real distance for every candidate: the index only suggests, the distance decides.

**Everybody in the city centre: 12,000 places within 2 km, and you return 20.**
Do not find 12,000 in order to sort them. Start with 100 m, double until 20 are inside. Here that checks 47 places instead of 18,004. The empty circles in a desert cost almost nothing, and all smaller circles together have a third of the area
of the last one.

**How do the copies on the nodes stay right?**
Not with "rows with a number higher than the last": a slow transaction commits later than a quick one that started after it, and is never seen. Ask for the oldest running transaction and read only what is older. Draw two overlapping
transactions; it takes a minute and few candidates know it.

**What is the cache key for a search?**
Not the position: two people never stand on the same centimetre. Either the cell (then fetch a larger circle and filter), or, as here, no cache for searches at all, because the search is the cheap part. Cache the *details*, under id and
version; then nothing ever has to be deleted from the cache.

**Mara is on node 1 and Ilo on node 2.**
A channel for each person. A node joins the channels of the friends of its people. Pub/sub forgets, so: join first and then read the latest position, repair every 15 seconds, and make every message a complete state.

**A phone is in a tunnel.**
Never queue. Keep the newest message for each friend; 40 friends are 40 messages after a minute or after an hour. It is right only because messages say "is at" and not "moved by".

**How do you hide a position but still show that somebody is near?**
Not with noise: the average gives it away. Snap to the middle of a cell, before it leaves the node, and compute distances from there.

## Questions that follow, with short answers

- *Why not a row lock and one big table for positions?* 333,000 updates a second on rows nobody needs in a minute. It is not data, it is a signal.
- *Why not Redis `GEOSEARCH`?* A good choice for a first version: a sorted set with a 52-bit geohash. It is one more hop, one thread, one key for each category, and the whole set on one shard.
- *How do you shard?* By ranges of the cell number, with borders at equal numbers of places, not by country. A circle at a border asks two shards.
- *A shard is too hot, New Year's Eve in the city?* More replicas for that range. The index is a copy and copies are cheap.
- *And 100 times more moving things, like cars?* Index in memory with the cells as buckets, updated in place, without a database. Measured here: see "moves per second" in the results.
- *Is a sphere exact enough?* 0.5 % off. For "2.0 km away" yes, for a property border no.
- *Is the friend feed exactly once?* No. At most once, plus repair. Say it plainly.
- *What if two nodes' clocks differ?* A person sends once a second at most; some milliseconds do not matter. A minute does, so watch the clocks.

## Common mistakes

1. Treating places and friends as one problem because both say "near".
2. Forgetting the neighbours of the cell, or knowing about them and forgetting the exact distance check afterwards.
3. Choosing one cell size for the city and the desert without saying what happens in each.
4. "I put it into Kafka" for positions that nobody will ever read again.
5. Sending every movement of every friend to a phone whose map is closed.
6. Caching by the exact position and being surprised by a hit rate of zero.
7. Speaking about privacy only when asked.
8. Naming S2 or H3 without being able to say what a cell number is. Two sentences are enough; have them ready.

## Practise with the code

Run `./run.sh up`, open `http://localhost:21200` and move the circle over the border of a cell. Then change one thing and watch which test fails: return only the centre cell in `Geohash.withNeighbours`, or make `changesSince` use the highest
number. Explaining *why* it fails is a good rehearsal.
