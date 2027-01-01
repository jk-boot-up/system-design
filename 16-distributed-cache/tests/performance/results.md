# Measured results

**Machine.** Apple M2 (arm64), 8 cores, 8 GB; Docker with 4 virtual processors and 3.8 GB. Measured on 1 January 2027. The desktop was in normal use, and the first run of the comparison with Redis had other builds beside it. Differences under about 20 % mean nothing; the two runs below differ by more than that.

## One node beside Redis
`./run.sh yardstick`: `redis-benchmark`, 50 connections, 100,000 random keys, values of 400 bytes. Both servers have 2 processors and 512 MB. A warm-up round before is not counted.

| | Pipeline | SET per second | p50 | GET per second | p50 |
|---|---|---|---|---|---|
| Our node | 1 | 69,832 | 0.36 ms | 65,963 | 0.36 ms |
| Redis 8.4.8 | 1 | 75,245 | 0.34 ms | 76,355 | 0.34 ms |
| Our node | 16 | 542,299 | 0.54 ms | 808,735 | 0.50 ms |
| Redis 8.4.8 | 16 | 727,008 | 0.91 ms | 734,754 | 0.56 ms |

The same again later that day, without other builds:

| | Pipeline | SET per second | p50 | GET per second | p50 |
|---|---|---|---|---|---|
| Our node | 1 | 50,192 | 0.49 ms | 49,196 | 0.50 ms |
| Redis 8.4.8 | 1 | 65,359 | 0.39 ms | 65,502 | 0.38 ms |
| Our node | 16 | 390,092 | 0.74 ms | 440,335 | 0.78 ms |
| Redis 8.4.8 | 16 | 566,893 | 1.17 ms | 581,734 | 0.70 ms |

The second run was slower for both, and we do not know why. Each run measures ours and Redis one after the other, so compare inside a run.

## The cluster under load
`./run.sh load`: three nodes with 64 MB for entries each, two catalogue services, PostgreSQL. 64 callers, 100,000 keys, Zipf 0.99, 20 seconds after the warm-up (10 seconds for the hot key).

```
64 clients, 100,000 keys, Zipf 0.99, values of 400 bytes
filling                    8,952 requests/s   p50 0.59 ms   p95 26.95 ms   p99 46.92 ms   max 137 ms   errors 0
reads                     23,154 requests/s   p50 0.61 ms   p95 19.25 ms   p99 24.90 ms   max 129 ms   errors 0
hit ratio              90.83 % (374,561 hits, 37,813 loads, 50,910 joined a request that was already on its way)

one key, no defence       74,632 requests/s   p50 0.46 ms   p95 2.60 ms   p99 6.61 ms   max 102 ms   errors 0
                       near 0, network 748,044, loads 64
one key, all defences  5,028,705 requests/s   p50 0.00 ms   p95 0.00 ms   p99 0.16 ms   max 987 ms   errors 0
                       near 50,298,978, network 16,602, loads 0

64 clients, 100,000 products, Zipf 0.99, two services
warm-up                      723 requests/s   p50 60.70 ms   p95 252.56 ms   p99 546.73 ms   max 2527 ms   errors 0
GET product                2,145 requests/s   p50 21.25 ms   p95 83.32 ms   p99 128.81 ms   max 321 ms   errors 0
```

Processor and memory in the middle of the HTTP run (100 percent is one processor):

| Container | Memory | Limit | Processor |
|---|---|---|---|
| catalog-1 | 240.4MiB | 320MiB | 99.15% |
| catalog-2 | 240.8MiB | 320MiB | 109.59% |
| cache-1 | 100.2MiB | 256MiB | 14.52% |
| cache-2 | 98.05MiB | 256MiB | 26.97% |
| cache-3 | 99.93MiB | 256MiB | 16.12% |
| postgres | 147.2MiB | 192MiB | 1.36% |
| load generator | 286.2MiB | 384MiB | 113.65% |

The load generator first had 256 MB and was killed for lack of memory in the HTTP part. It now has 384 MB and a fixed heap. The first two parts were measured before that change, the HTTP part and the next one after it.

## A node dies under load
The same command, last part: a steady load, `cache-2` killed during second 8 and started again about seven seconds later.

```
second  answered  failed     hits    loads  from copies  direct  slowest ms nodes
     1     3,668       0    1,519    1,862            0       0          91 3
     2     5,957       0    3,111    2,392            0       0          57 3
     3     7,992       0    4,688    2,728            0       0          31 3
     4     9,699       0    6,109    2,846            0       0          26 3
     5    11,685       0    7,899    3,052            0       0          20 3
     6    12,895       0    8,916    3,029            0       0          19 3
     7    14,258       0   10,173    2,990            0       0          19 3
     8     6,308       0    3,990    1,755          861     667         192 3
     9     6,782       0    4,022    1,891          553     697         168 2
    10    12,097       0    8,642    2,254            0       0          32 2
    11    14,997       0   11,070    2,644            0       0        1520 2
    12    10,050       0    7,312    1,618            0       0          36 2
    13     9,004       0    6,552    1,440            0       0          48 2
    14    10,934       0    8,075    1,623            0       0          35 2
    15     9,101       0    6,742    1,351            0       0          56 2
    16     7,350       0    5,469      972            0       0          48 2
    17     3,785       0    2,656      650           74       0         263 3
    18     4,507       0    2,954      915            0       0         102 3
    19     4,805       0    3,451      718            0       0         192 3
    20     4,304       0    3,184      542            0       0          88 3
    21     6,998       0    5,281      840            0       0          49 3
    22     8,489       0    6,314    1,051            0       0          40 3
```

These results are discussed in [document 14](../../design/14-capacity-and-performance.md).
