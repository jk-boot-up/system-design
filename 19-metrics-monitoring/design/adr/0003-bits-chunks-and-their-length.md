# 0003 Delta of delta for time, XOR for values, 120 samples a chunk

## Context

A sample is 16 bytes: a time and a double. At 66 667 a second that is 92 GB a day. General compression needs large blocks to work well, and then a query for one value unpacks a large block.

## Options

| Option | Size | What it costs |
|---|---|---|
| 16 bytes as they are | 16 | disk, page cache and network, eight times too much |
| Blocks compressed with a general method | about 3 to 5, depending on the data | the open block is not readable while it is being filled; every read unpacks kilobytes |
| Delta of delta and XOR, bit by bit | measured: 0.42 for a constant, 2.23 for a counter, 6.08 for a gauge with one decimal, 7.44 for random numbers | samples can only be read from the start of a chunk; time must grow |

The length of a chunk, measured with a counter (`StoreBench`):

| Samples | Bytes a sample | Time to read the last one |
|---|---|---|
| 30 | 2.87 | 0.8 µs |
| 120 | 2.27 | 3.1 µs |
| 480 | 2.10 | 12.3 µs |

## Decision

`XorChunk` with 120 samples. Beyond that the size hardly falls while the time to enter a chunk grows in step with its length.

Two more choices make the common case cheap:

- The scraper writes the **planned** time of a scrape when it was at most 1 % of the interval late. The distance between samples is then exactly constant and costs one bit instead of nine. Measured: 2.23 bytes a sample without jitter, 3.19 with up to 20 ms of it.
- A chunk ends where a block will end. A block is then written by copying chunks, without encoding anything again.

## Consequences

- Random numbers hardly compress: 7.44 of 8 bytes for the value. A gauge with one decimal is nearly as bad, because 0.1 has no short form in binary. Exporting such a value in whole units (milliseconds, bytes) helps more than any setting here.
- The time in a graph may be up to 150 ms away from the truth at an interval of 15 s. Nobody can see that in a graph with one dot every 15 s.
- One wrong bit makes the rest of a chunk unreadable. Each chunk has a checksum, and a query that meets a bad one fails instead of drawing nonsense.

## When to choose differently

Longer chunks for cold data that is only ever read as a whole. An encoding for whole numbers when all values are integers. A columnar file format (Parquet) when a data team wants to read the history with its own tools.
