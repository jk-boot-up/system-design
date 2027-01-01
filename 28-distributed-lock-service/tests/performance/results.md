# Measured results

Apple M2, 8 cores, 8 GB, macOS; Docker with 4 processors and 4 GB; Java 25; 1 January 2027. No other builds were running; the desktop was in normal use. Five nodes of 192 MB, PostgreSQL and the load client share the four processors and **one disk**, so five nodes write to the same disk at the same moment.

Every client sends its next request when the last one is answered. An acquire and a release are two operations; the times are for the pair.

## Load

`./run.sh load`, on nodes that had already carried one full run:

| Phase | Clients | Operations per second | p50 ms | p95 ms | p99 ms | max ms | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| warm-up, not counted | 32 | 2235 | 24.9 | 47.7 | 109.7 | 212.7 | 0 |
| own lock: acquire and release | 1 | 613 | 2.9 | 4.8 | 10.2 | 98.1 | 0 |
| own lock: acquire and release | 16 | 3393 | 8.8 | 14.6 | 26.0 | 53.8 | 0 |
| own lock: acquire and release | 64 | 5947 | 17.6 | 41.0 | 96.6 | 158.6 | 0 |
| own lock: acquire and release | 128 | 7517 | 29.7 | 59.6 | 124.2 | 196.2 | 0 |
| one lock for all: wait, acquire, release | 32 | 1081 | 54.6 | 91.0 | 142.9 | 189.5 | 0 |
| check: holders at the same time or tokens out of order | | 0 | | | | | |
| read, linearizable | 64 | 13953 | 4.0 | 8.5 | 14.3 | 151.1 | 0 |
| warm-up of the followers, not counted | 64 | 9919 | 5.2 | 14.4 | 26.1 | 65.2 | 0 |
| read, any node, may be old | 64 | 14120 | 4.0 | 8.4 | 15.2 | 53.3 | 0 |

The run before, on nodes that had just started:

| Phase | Clients | Operations per second | p50 ms | p95 ms | p99 ms | max ms | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| warm-up, not counted | 32 | 1237 | 43.2 | 106.3 | 183.9 | 277.3 | 0 |
| own lock: acquire and release | 1 | 460 | 3.6 | 8.6 | 16.3 | 31.0 | 0 |
| own lock: acquire and release | 16 | 2230 | 11.9 | 29.5 | 57.8 | 101.9 | 0 |
| own lock: acquire and release | 64 | 5669 | 18.5 | 42.8 | 97.6 | 164.1 | 0 |
| own lock: acquire and release | 128 | 7028 | 29.9 | 69.0 | 158.7 | 278.0 | 0 |
| one lock for all: wait, acquire, release | 32 | 998 | 58.1 | 107.0 | 177.0 | 229.4 | 0 |
| check: holders at the same time or tokens out of order | | 0 | | | | | |
| read, linearizable | 64 | 10445 | 4.7 | 13.6 | 31.2 | 123.2 | 0 |
| warm-up of the followers, not counted | 64 | 3563 | 13.4 | 46.9 | 84.4 | 177.6 | 0 |
| read, any node, may be old | 64 | 8242 | 6.2 | 17.9 | 33.0 | 89.7 | 0 |

## The leader is killed

Last part of `./run.sh load`. One client takes and releases a lock without pause:

```
== The leader is killed under load
node 3 killed
5507 pairs of acquire and release, longest gap 2818 ms, session still alive: true
```

In another run the gap was 1,575 ms. In four runs of `./run.sh demo` a new leader was ready after 956, 1,582, 1,641 and 1,273 ms.

## Three kinds of lock

`./run.sh compare`:

| Lock | Clients | Operations per second | p50 ms | p95 ms | p99 ms | max ms | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| warm-up, not counted | 16 | 59796 | 0.2 | 2.0 | 6.0 | 121.9 | 0 |
| one Redis, key that expires | 16 | 67540 | 0.2 | 1.9 | 4.8 | 141.0 | 0 |
| warm-up, not counted | 16 | 19694 | 1.3 | 3.1 | 5.8 | 51.2 | 0 |
| one PostgreSQL, a row | 16 | 22717 | 1.2 | 2.1 | 4.4 | 71.6 | 0 |
| warm-up, not counted | 16 | 2180 | 12.1 | 28.4 | 61.6 | 86.2 | 0 |
| this service, five nodes | 16 | 2342 | 11.8 | 24.7 | 52.0 | 103.9 | 0 |

## Disk

From `locks_disk_sync_seconds` of one node after a load run: 33,038 writes within 20 ms, 67 percent of them under 1 ms, 96 percent under 2 ms.

## Simulator

`RandomHistoriesTest`: 150 seeds, 1,600,173 messages, 79,635 entries committed, 23,940 locks granted, 816 sessions lost, 3,081 crashes, 1,447 terms, no rule broken. With disks that report a write before it happened, 37 of 40 histories break a rule, which shows that the checks can find such a fault.

## Memory

Java's own count of a leading node after the load, with a heap of 86 MB: heap 85 MB, everything else 48 MB, and at the peak 22 MB of working memory of the compiler, which the C library gives back late. In sum the container showed 192 MB. With a heap of a third of the limit and fewer memory pools the leader stayed at 159 MB.

What these numbers mean is in [document 14](../../design/14-capacity-and-performance.md).
