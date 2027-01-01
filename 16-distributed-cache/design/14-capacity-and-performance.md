# 14 Capacity and performance

Three kinds of numbers appear here, and each table says which kind it holds: **assumed**, **calculated** and **measured**.

## From products to nodes

| Step | Arithmetic | Result |
|---|---|---|
| Products | assumed | 100,000,000 |
| One entry | 500 bytes of key and value (assumed), about 200 of overhead (measured with `StoreBench`) | 700 bytes |
| Everything once | 100,000,000 × 700 | 70 GB |
| With a copy on a second node | 70 × 2 | 140 GB |
| Reads at the peak | assumed | 1,000,000 a second |
| Bytes on the wire | 1,000,000 × 600, with the protocol | 600 MB a second |

Memory and reads ask for different numbers of nodes:

| Question | Arithmetic | Nodes |
|---|---|---|
| Only the most popular 20 %, with copies, 6 GB for entries in each node, the fullest node 15 % above the average | 28 GB × 1.15 / 6 | 6 |
| What would these 6 have to do? | 167,000 reads and 100 MB a second each | Too much: a full gigabit, and far more than we measured without pipelining |
| **Chosen** | 42,000 reads and 25 MB a second each; 48,000 reads on the fullest | **24** |

So the reads decide, and the memory comes along: 24 × 6 GB are 144 GB. That is enough for almost everything twice, which changes the hit ratio. A node gets 12 GB from Kubernetes, because Java needs room beside the entries: 288 GB in all.

## The hit ratio, calculated

With room for everything, a read misses only when the life of the entry is over. A key that is asked for λ times a second and lives T seconds misses once in every 1 + λT reads. Summed over 100 million products with Zipf 0.99 and one million reads a second:

| Life of an entry | Hit ratio | Queries on the database | Entries in memory at one time |
|---|---|---|---|
| 10 minutes | 92.2 % | 78,000 a second | 47 million |
| **1 hour** | **97.7 %** | **22,700 a second** | **82 million** |

82 million entries with copies are 114 GB, or 4.8 GB on an average node and 5.5 GB on the fullest. They fit into 6 GB, so the calculation may leave eviction out. It also shows why production uses an hour: changes delete their keys, so a long life does not mean old values.

**22,700 queries a second are still too much for one database.** At 30 ms each, 680 of them run at the same time (rate times duration). If one server does 3,000 such queries a second (assumed), this takes eight read replicas. Without the cache it would be more than 330.

An empty cache is the worst case: then all of it arrives at once. Each application process allows 16 loads at a time and answers 503 beyond that, so the database survives while the cache fills.

## Measured: one node beside Redis

`./run.sh yardstick`, 50 connections, values of 400 bytes, 2 processors each. Two runs on the same day; the whole table is in [results](../tests/performance/results.md).

| | Pipeline | GET a second, two runs | Our node against Redis |
|---|---|---|---|
| Our node | 1 | 49,000 and 66,000 | 75 % and 86 % |
| Redis 8.4.8 | 1 | 66,000 and 76,000 | |
| Our node | 16 | 440,000 and 809,000 | 76 % and 110 % |
| Redis 8.4.8 | 16 | 582,000 and 735,000 | |

The runs differ by up to a factor of 1.8, so they do not show that either one is faster with pipelining. What they do show: the 48,000 reads a second of the fullest node are about what one node did in the slower run with two processors and no pipelining. That leaves no reserve. The client sends requests of many callers over two connections, which works like a pipeline and gives the reserve back. A test on real servers has to confirm that before anybody promises it.

## Measured: the cluster on one laptop

Three nodes, two catalogue services, PostgreSQL and the load generator share four virtual processors. 64 callers, 100,000 keys, Zipf 0.99.

| Load | Requests a second | p50 | p95 | p99 | Errors |
|---|---|---|---|---|---|
| Through the client library; a miss costs 5 ms | 23,154 | 0.61 ms | 19.25 ms | 24.90 ms | 0 |
| One key, no defence | 74,632 | 0.46 ms | 2.60 ms | 6.61 ms | 0 |
| One key, near cache on | 5,028,705 | below 0.01 ms | below 0.01 ms | 0.16 ms | 0 |
| Products over HTTP; a miss costs 30 ms and more | 2,145 | 21.25 ms | 83.32 ms | 128.81 ms | 0 |

- **Two goals were not reached here.** The specification wants 99 of 100 reads under 5 ms; the first line has 24.90 ms. Document 13 wants 99 of 100 product reads under 50 ms; the last line has 128.81 ms.
- One reason is the hit ratio of 90.8 % in the first line. The run was still filling the cache: the memory of the three nodes holds all 100,000 entries twice, so the misses were mostly keys that nobody had asked for before. More than one request in a hundred was a miss, so the slowest one percent are misses.
- The other reason is the laptop. In the HTTP run the two services used about one processor each and the generator another, while each cache node used less than a third of one. **The cache was not the limit; the services in front of it were.**
- The hot key shows the largest effect of all. The node got 16,602 requests out of 50 million.

## Measured: sixty buyers at the same moment

One product that is not cached, 60 requests at once, half of them on each service (`./run.sh demo`):

| Protection | Queries on the database |
|---|---|
| None | 60 |
| One load per process | 2 |
| Leases | 1 |

## Measured: a node dies under load

`./run.sh load`, last part. The load is steady; `cache-2` is killed during second 8 and started again about seven seconds later.

| Second | Answered | Failed | From copies | Straight from the database | Slowest | Nodes on the map |
|---|---|---|---|---|---|---|
| 7 | 14,258 | 0 | 0 | 0 | 19 ms | 3 |
| 8 | 6,308 | 0 | 861 | 667 | 192 ms | 3 |
| 9 | 6,782 | 0 | 553 | 697 | 168 ms | 2 |
| 10 | 12,097 | 0 | 0 | 0 | 32 ms | 2 |
| 11 | 14,997 | 0 | 0 | 0 | 1,520 ms | 2 |
| 17 | 3,785 | 0 | 74 | 0 | 263 ms | 3 |
| 22 | 8,489 | 0 | 0 | 0 | 40 ms | 3 |

- **No request failed**, and the map had two nodes within two seconds. That is the goal of the specification.
- For these two seconds the rate fell by half, because requests to the dead node wait 150 ms before they ask the copy.
- One request in second 11 took 1.5 s. We did not trace it. A wait for a lease that died with the node would fit, as a lease ends after two seconds.
- The return costs more than the death. From second 17 to 20 the rate was about a third of the normal one: a cold Java process starts on the same four processors and its share of the entries is moved to it. On separate machines the start would not take processors from the others.

## The bottleneck, and what comes after it

1. **Here: the processors of the applications.** HTTP and JSON cost far more than the lookup.
2. **In production: the database behind the misses.** One more point of hit ratio saves 10,000 queries a second. No number of cache nodes does that.
3. **One hot key.** With Zipf 0.99 over 100 million products the first one gets 4.8 % of all reads, 48,000 a second. That would double the load of its node. The near cache turns it into one request a second for each process.
4. **The network of a node.** 25 MB a second are fine. With values of 10 kB it would be 420 MB, and the network would decide the number of nodes.

## Ten times more: 10 million reads a second

- **240 nodes** by the same arithmetic. The data does not grow, so each node is nearly empty: take small machines with a good network, or put three copies on them and read from all.
- **Connections become the limit.** Each process keeps two connections to every node. 100 processes make 200 on a node; 1,000 processes make 2,000, and we allow 1,000. This is the point for a proxy, or for one cluster per group of applications.
- **The map grows.** 240 nodes with 160 points each are 38,400 points, about 600 kB in every client, built again at each change. Fewer points per node are enough then.
- **Three voters watch 240 nodes**, which is 960 pings a second for each. That works. Record 0005 sees the limit at some hundred nodes.
- Hits rise by themselves: the same products are read ten times as often. The database still gets most of the misses that it has today, and a longer life helps most.

## A hundred times more: 100 million a second

- **Not one cluster.** Cells with their own cache, their own map and their own database replicas, and each user belongs to one cell. A mistake then hurts one cell.
- Every popular product is now hot, in every cell. The near cache becomes the first layer for thousands of keys, and a cache at the edge of the network answers most product pages before they arrive here.
- Changes must reach all cells. The row written in the same transaction stays; a log such as Kafka carries it to each cell in place of a direct delete.
- What does **not** change: the owner comes from the ring, a delete ends a lease, and the application must be right without the cache.
