# Distributed cache: specification

## 1. The problem
A shop reads its product pages a thousand times more often than it changes them. Each page needs a query that joins many tables and takes about 30 ms. The database can do some thousand of these per second; the shop needs a million reads per second on a busy evening. So the finished answers are kept in memory, spread over many machines, and the database is asked only when an answer is missing.

That sentence hides all of the difficulty. Memory is smaller than the data. Machines die. Prices change. And when a popular answer is missing, a thousand people ask for it in the same moment.

This system contains three parts, and all of them are built here:

| Part | What it is |
|---|---|
| `cache-node` | One machine's worth of memory: store, eviction, expiry, copies, membership, protocol. Written by hand on the plain Java Development Kit (JDK) |
| `cache-client` | The library inside each application: finds the right node, and protects the database |
| `catalog-api` | A product catalogue on PostgreSQL that uses the two, so that everything can be seen working |

## 2. What it must do
| | Requirement | Where |
|---|---|---|
| F1 | Get, set with a time to live, delete; keys up to 250 bytes, values up to 1 MB | `CommandHandler` |
| F2 | Never use more memory than configured; throw out what is worth least | `TinyLfuPolicy`, ADR 0001 |
| F3 | Never return a value past its time to live | `Segment.live` |
| F4 | Spread keys over nodes; when a node joins or leaves, only its share moves | `HashRing`, ADR 0002 |
| F5 | Keep every value on two nodes; survive the death of one node without a wave of misses | `Replicator`, ADR 0004 |
| F6 | Notice a dead node and give its keys to others without a person | `Membership`, ADR 0005 |
| F7 | Grow and shrink while it is in use | `Rebalancer` |
| F8 | A missing key causes one load, however many ask | `LoadingCache`, ADR 0007 |
| F9 | After a change in the database, readers see the new value; a failure in between may delay that but not prevent it | `InvalidationRelay`, ADR 0006 |
| F10 | One key that everybody wants does not overload its node | `HotKeys`, `NearCache`, ADR 0010 |
| F11 | When the cache is gone, the application still answers, and the database survives | `CircuitBreaker`, load limit |

**Not included:** lists, sets, scripts and transactions as in Redis; several data centres; users with different rights; storage on disk.

## 3. How well it must do it
| | Goal | Why this number |
|---|---|---|
| Speed | 99 of 100 reads under 5 ms at the client, in one data centre | The page has 100 ms in all and makes several reads |
| Throughput | 1,000,000 reads per second over all nodes | See document 14 |
| Hit ratio | At least 95 % at the size of production | There the memory holds all products, and a life of one hour gives 97.7 % by calculation (document 14). Each point below adds 10,000 queries per second |
| Failover | A dead node is replaced in under 2 seconds; no failed request meanwhile | Reads go to the copy in this time |
| Availability | 99.99 % for "the application gets an answer", with or without the cache | 4 minutes per month |

## 4. What it promises about correctness
A cache is a set of copies, and copies can be old. The useful question is: how old, and when?

| Situation | A reader may see an old value for |
|---|---|
| Normal: a change through `catalog-api` | the milliseconds between the commit and the delete |
| The key is hot, and the reader is on another process | up to 1 second (near cache) |
| The process dies between commit and delete, or a node is down | about 2 seconds, then the relay repeats the delete; longer while the cluster cannot confirm |
| Somebody changes a row by hand in the database | up to the time to live: 10 minutes ± 10 % here, one hour in production |

It never promises that a value *is* there. Any key may be missing at any time, and the application must be right without the cache.

## 5. The design in ten sentences
1. A hash places each key on a ring of 2^64 positions; each node owns many small arcs of this ring.
2. The owner of the arc answers for the key; the next different node on the ring keeps a copy.
3. Clients hold the same map of the ring and go straight to the owner.
4. In a node, 16 segments with a lock each keep entries, an eviction policy and timers.
5. When memory is full, a small frequency sketch decides whether the new entry is worth more than the one it would push out.
6. Three nodes vote on changes of the map; a node that cannot hear a majority stops answering.
7. When a node dies, it leaves the ring, and the holder of each copy is the new owner without any move of data.
8. On a miss, the node gives one caller the right to load; all others wait for its result.
9. A change deletes the key after the commit, and a row written in the same transaction makes sure it is deleted again two seconds later.
10. A key with more than 500 requests per second is kept inside the applications for one second.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--the-design-in-ten-sentences.dark.svg">
  <img alt="The design in ten sentences diagram" src="diagrams/spec--the-design-in-ten-sentences.light.svg">
</picture>

## 6. The life of a read
1. Is the value in the near cache of this process? Then answer. Only hot keys are there.
2. Is another request for the same key on its way in this process? Then wait for its result.
3. Ask the owner with `GETL`. It answers `HIT` with the value, `LEASE` with a token, or `WAIT`.
4. `HIT`: answer. If the end of the life is near, perhaps reload in the background.
5. `LEASE`: read the database, answer, store with the token.
6. `WAIT`: ask again after 5 to 160 ms, for 3 seconds at most.
7. The owner is silent for 150 ms: ask the copy with `GETR`. If that fails too: read the database, within the limit of 16 loads at a time.

## 7. Limits that are set on purpose
| Limit | Value | What happens at the limit |
|---|---|---|
| Key | 250 bytes, no spaces | `ERR` |
| Value | the smaller of 1 MB and half a segment | `TOOBIG`, or the connection ends above 1 MB |
| Connections per node | 1,000 | The next one is closed at once and counted |
| Unanswered commands per connection | 10,000 | Fails at once in the client |
| Concurrent loads per process | 16, with 500 ms of waiting | Status 503 with `Retry-After` |
| Remembered deletes per segment | 20,000 for 30 seconds | Beyond that a very late copy could bring a value back |

## 8. Words
| Word | Meaning here |
|---|---|
| Owner | The node that answers for a key |
| Copy | The second node with the same entry; it answers only when the owner is silent |
| Epoch | The number of the cluster map; the higher one is right |
| Incarnation | A number that is new at each start of a node; it says "same name, empty memory" |
| Lease | The right to load one key, for two seconds, for one caller |
| Fenced | A node that does not answer because it cannot hear a majority |
| Near cache | A few hot values inside the application |
| Stampede | Many callers that load the same missing key at the same time |
