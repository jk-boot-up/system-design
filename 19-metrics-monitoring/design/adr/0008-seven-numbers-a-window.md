# 0008 Coarse copies with seven numbers a window

## Context

A graph over 90 days reads 518 400 raw samples a series to draw about 1 000 points. It is slow, and keeping raw samples for years is expensive. What do we keep of a window of five minutes or an hour, so that later questions still have right answers?

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Keep raw samples only | always exact | measured: 196 ms to read 90 days of 10 series |
| Every n-th sample | simple | a peak between two kept samples is gone |
| The average of each window | small | an average of averages is wrong; peaks are flat; the increase of a counter cannot be found |
| Count, sum, min, max, first, last, increase | every function has a right answer | seven chunks a series instead of one |

Reading the same 90 days takes 40 ms from five-minute windows and 6 ms from hourly ones.

## Decision

`Downsampler` stores seven numbers a window. The engine tells the store what it is going to compute (`Want`), and the store answers with the fitting ones:

- `avg_over_time` is SUM over COUNT, each added up first.
- `max_over_time` reads MAX, so a peak of one scrape is visible after two years.
- `rate` gets a small set of points built from FIRST, LAST and INCREASE. They have the same increase as the raw samples, also when the counter restarted inside the window, and they join up with raw samples on both sides. A test compares both on a counter that restarts every 25 samples on average.

The coarsest window that is not longer than the step of the graph is used, and for functions over a range at least two windows must fit into the range.

## Consequences

- The five-minute copy is **not** small: seven numbers a window are 42 % of the bytes of the raw counters it was made from. The hourly copy takes 6 %. The gain of the first is time, the gain of the second is both.
- Stale markers are lost in coarse copies. The end of a series is only known to within a window.
- `histogram_quantile` works on coarse copies without any extra code, because buckets are counters.

## When to choose differently

Recording rules, when only a few known questions are asked about the past: they store the answer of one query and nothing else. Raw data in object storage, when an exact value from last year may be needed as evidence.
