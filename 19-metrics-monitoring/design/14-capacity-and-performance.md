# 14 Capacity and performance

## The estimate

| Step | Arithmetic | Result |
|---|---|---|
| Active series | 2 000 targets × 500 series | 1 000 000 |
| Samples a second | 1 000 000 ÷ 15 s | 66 667 |
| Scrapes a second | 2 000 ÷ 15 s | 133 |
| Samples a day | 66 667 × 86 400 | 5.76 billion |
| Without compression | 5.76 billion × 16 bytes | 92 GB a day |
| With 1.97 bytes a sample (a mix, see below) | 5.76 billion × 1.97 | 11.3 GB a day |
| Raw, 15 days | 15 × 11.3 GB | 170 GB |
| Text over the network | 1 000 000 lines × 56 bytes ÷ 15 s | 3.7 MB a second, about a tenth of it compressed |
| Log for three hours | 66 667 × 10 800 s × 11 bytes | 7.9 GB |
| Heap | 1 000 000 × (950 bytes for labels, index and objects + 720 samples × 2.3 bytes) | 2.6 GB, plus room for queries |

The mix: half of the series do not change (1/2 × 0.42), a third are counters (1/3 × 2.23), a sixth are gauges (1/6 × 6.08).

**Coarse copies, 5 minutes.** 288 windows a day × 7 numbers = 2 016 numbers a series, against 5 760 raw samples. That is 35 % of the raw numbers; measured on 90 days of counters it is 42 % of the raw bytes, and not almost nothing, as one might expect. The gain is in reading: a query reads one or three of the seven, so 288 to 864 numbers instead of 5 760. **One hour:** 24 × 7 = 168 numbers a day, 3 % of the raw samples, measured 6 % of the bytes.

**One server is enough.** Everything but the heap is far from a limit, and the heap fits into one machine. Two servers are for safety, not for load.

## Measured on this computer

Apple M2 (8 cores, 8 GB), macOS 26.3; Docker Desktop with 4 cores and 3.8 GB; Java 25.0.1; 1 January 2027. The commands are in [results](../tests/performance/results.md).

### The store alone, in one process

| What | Result |
|---|---|
| Append, one thread, batches of 500, log included | 2.8 million samples a second |
| Heap in use with 100 000 series of 500 samples | 212 MB: 117 MB of chunks and about 950 bytes a series for everything else |
| Replay of 50 million samples at the start | 23 s |
| Graph with 241 steps over 2 000 series, summed by instance | 97 ms |
| Select 1 of a million series by name and instance | 15 µs |
| Select 200 by name and job | 97 µs |
| Select by name and a pattern on 2 000 instances | 29 000 µs: the pattern is tried on every value and 1 111 lists are united |

### One server over HTTP

| What | Count | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|
| graph: one number, 1 machine | 75 | 3.7 | 150.0 | 171.1 |
| graph: rate of 1 machine, summed | 75 | 9.1 | 147.3 | 185.5 |
| graph: rate of all machines, summed | 75 | 931.4 | 1680.9 | 1965.6 |
| push of 500 samples | 36500 | 1.9 | 7.3 | 164.2 |

The load generator and the server each had two cores and 384 MB, in the same Docker network.

### Against others with the same samples

| | Bytes a sample | 960 000 samples written in | 5 minutes of 100 series summed in |
|---|---|---|---|
| Ours | 2.25 | 4 646 ms | 3.37 ms |
| PostgreSQL 18, table with primary key | 93.5 | 6 276 ms | 5.44 ms |

Read this with care. PostgreSQL gives transactions, updates and joins for its bytes; its durability was the default for the container; the query times are single values of the last of 30 rounds and include the driver.

## The bottleneck

1. **Memory, by the number of series.** It grows with labels, not with time. This is the limit that is hit first, and nearly always by accident.
2. **The append lock.** All writes go through one lock. The benchmark shows what one thread can do behind it: about 40 times what a million series need. More threads do not help, and are not needed.
3. **Over HTTP the text is the work, not the store.** Over HTTP we measured 304 166 samples a second against 2.8 million in the process. Most of the difference is parsing numbers and building label sets for each push; the graphs that were drawn meanwhile took their share. A scrape is cheaper than a push, because it recognises its lines from the last time.
4. **Queries.** A selector that reads 20 million samples needs 320 MB for the numbers alone. That is why the limit exists, why it is lower in a small heap (one query may fill a quarter of it), and why only four run at a time.
5. **The start.** Three hours of log are read before the server is ready. With 720 million samples and the measured speed that takes about 330 s. The other server covers this time.

## At ten times: 10 million series

One heap of 26 GB would work badly: long pauses, almost an hour of replay. So the targets are split.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/capacity-and-performance--at-ten-times-10-million-series.dark.svg">
  <img alt="At ten times: 10 million series diagram" src="diagrams/capacity-and-performance--at-ten-times-10-million-series.light.svg">
</picture>

- Each pair scrapes a tenth. Nothing else about it changes.
- Rules about one target stay in its pair. Rules over all targets move to the query layer, or work on recorded sums.
- The query layer asks all pairs and adds up. `sum`, `count`, `min`, `max` combine; `avg` is asked as sum and count; quantiles are asked as buckets.
- Adding an eleventh pair moves most targets to another one with a plain modulo. Their old samples stay where they were, which is no problem as long as every query asks everybody.

## At a hundred times: 100 million series

- Blocks go to object storage after two hours; the servers keep only a day. Blocks never change, so this is a copy and nothing more.
- Query servers without state read index and chunks from there, with a cache. Merging and coarse copies become a job of their own.
- 6.7 million samples a second are about 370 MB of text a second. Scraping happens near the targets, in each region, and only sums travel between regions.
- Teams get limits of their own, because now somebody is always about to explode.
- This is the point at which running it yourself has to be compared with buying it.

## What would make one server faster

| Step | Gain | Why it was not done |
|---|---|---|
| Append locks per group of series | more writing threads | order between log and memory gets difficult; one thread is enough |
| A binary format for pushes | parsing almost gone | every client would need a library; text can be read with `curl` |
| Chunks outside of the Java heap | shorter pauses at millions of series | more code with addresses; not needed at this size |
| Reading chunks in parallel for one query | big graphs faster | four queries at a time already use the cores |
