# Performance results

## Machine

Apple M2 (8 cores, 8 GB), macOS 26.3; Docker Desktop with 4 cores and 3.8 GB; Java 25.0.1; 1 January 2027. While these numbers were taken other builds were running on the same computer (load average well above the number of cores for part of the time). They are therefore lower limits: a quiet machine is faster. Ratios (bytes, coarse against raw) do not depend on that.

## One server over HTTP: pushes and graphs at the same time

Command: `./run.sh load` (`tests/performance/load.sh 60 100 500 4 2`). One metrics server with 384 MB and 2 cores, production block length, empty volume. The generator runs in a container of the same network with 2 cores. Four threads push samples of 100 machines with 500 series each, 15 pretended seconds apart, as fast as they are taken. Two viewers draw three graphs over the newest 15 minutes, one after the other, with 0.2 s between graphs.

```
100 machines × 500 series, 4 pushers, 2 viewers, 60 s
samples stored: 18,250,000 = 304,166 a second; failed requests: 0
milliseconds                                count      p50      p95      p99
graph: one number, 1 machine                   75      3.7    150.0    171.1
graph: rate of 1 machine, summed               75      9.1    147.3    185.5
graph: rate of all machines, summed            75    931.4   1680.9   1965.6
push of 500 samples                         36500      1.9      7.3    164.2
server after the test: memory 341.1MiB / 384MiB
```

What limits them: we did not profile it, so this is what the numbers suggest, not a proof. Half of the pushes are answered within 2 ms. The graph over all 100 machines reads every pushed series of its name and takes about a second, and two viewers keep asking for it. The slowest 1 of 100 pushes waits 164 ms, which fits four pushers and two such queries that share two cores. No request failed. Memory ended at 341 of 384 MB; part of that is files in the cache of the system, so it is not the size of the heap.

## The store alone

Command: `./run.sh bench` (`StoreBench`, heap 512 MB, one thread).

```
append: 50,000,000 samples of 100,000 series in 17996 ms = 2,778,401 a second, one thread
head: 116,663,943 bytes of chunks, 211,856,280 bytes of heap in use, log 599,255,690 bytes
replay: 23110 ms for 100200 records
graph of 240 steps over 2 000 series: 96.9 ms
chunk of  15 samples: 3.73 bytes/sample, 0.63 us to read its last sample
chunk of  30 samples: 2.87 bytes/sample, 0.78 us to read its last sample
chunk of  60 samples: 2.45 bytes/sample, 1.68 us to read its last sample
chunk of 120 samples: 2.27 bytes/sample, 3.11 us to read its last sample
chunk of 240 samples: 2.15 bytes/sample, 6.36 us to read its last sample
chunk of 480 samples: 2.10 bytes/sample, 12.25 us to read its last sample
chunk of 960 samples: 2.09 bytes/sample, 28.43 us to read its last sample
backfill of 90 days, 10 series: 68717 ms, 369 blocks
resolution    0 s: 517,920 points a series, 11,670,950 bytes
resolution  300 s: 25,896 points a series, 4,872,846 bytes
resolution 3600 s: 2,158 points a series, 718,086 bytes
read 90 days of 10 series at resolution 0 s: 196.3 ms
read 90 days of 10 series at resolution 300 s: 39.5 ms
read 90 days of 10 series at resolution 3600 s: 5.8 ms
bytes/sample constant                     0.42
bytes/sample counter, 0 to 200 a scrape   2.23
bytes/sample same, 0 to 20 ms of jitter   3.19
bytes/sample gauge with one decimal       6.08
bytes/sample random doubles               7.44
select [__name__="metric_7", instance="host42"] from 1 000 000 series: 1 found, 15 us
select [__name__="metric_7", job="job3"] from 1 000 000 series: 200 found, 97 us
select [__name__="metric_7", instance=~"host1.*"] from 1 000 000 series: 1111 found, 29016 us
```

How to read it:

- *append* includes the log, not the fsync. Batches hold 500 samples and reuse their series, as the scraper does.
- *heap* is what the whole test process used after a collection, so the cost per series is a little too high rather than too low.
- *chunk of n samples* shows why 120: 2.27 bytes a sample against 2.10 at 480, and a quarter of the time to reach the last value.
- *90 days* are written with a pretended clock and the production settings: blocks of 2 hours, merged up to 18, windows of 5 minutes and 1 hour.

## Yardsticks

Command: `./gradlew test -PwithContainers --tests '*YardstickIT'` in `services/metrics-server`.

```
YARDSTICK postgres: 960000 samples; write 6276 ms sql, 4646 ms ours; 93.5 bytes/sample sql, 2.25 ours (41 times less); last of 30 queries 5.44 ms sql, 3.37 ms ours
YARDSTICK prometheus: 38 queries, 8751 numbers compared, 0 queries differ
```

- **PostgreSQL** gets one statement per scrape round with arrays, a primary key on series and time, and default settings. Both stores must give the same sum.
- **Prometheus** gets the same samples through `promtool`. Both must return the same series and the same numbers, to nine digits, for graphs of about 80 steps.

## The stack while the demo runs

```
metrics-monitoring-metrics-a-1 132MiB / 384MiB
metrics-monitoring-alert-router-1 111.1MiB / 192MiB
metrics-monitoring-demo-shop-1 118.9MiB / 224MiB
metrics-monitoring-metrics-b-1 172.8MiB / 384MiB
```
