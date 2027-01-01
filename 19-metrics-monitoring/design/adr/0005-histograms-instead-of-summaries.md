# 0005 Durations as histograms, not as finished quantiles

## Context

"95 % of requests are faster than …" is the number that people want. Who computes it: each instance for itself (a summary), or the server from counts (a histogram)?

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Summary: the instance reports its own p95 | exact for this instance; one series per quantile | cannot be combined. Instance A with 1 000 requests and a p95 of 10 ms, B with 10 requests and 900 ms: neither 455 ms nor any other mix is the p95 of both |
| Histogram: counts per bucket | counts add up over instances, routes and time; the quantile can be chosen later | one series per bucket, 10 here; the answer is only as fine as the buckets |
| Average only | two series | hides exactly the slow requests that we look for |
| Histogram with buckets that grow by a fixed factor, as one structured value | fine and cheap | a different sample type in the store, the text format and the query language |

## Decision

Histograms with cumulative buckets (`le`), and `histogram_quantile` in `Histograms`.

- Inside a bucket the values are assumed to be spread evenly. With limits at 250 and 500 ms an answer of 400 ms means "between 250 and 500".
- Above the last limit the answer is the last limit: "at least this much".
- Put one bucket limit exactly at the promise to the customer. "Share of requests under 0.5 s" is then a division of two counters and has no error at all.

## Consequences

- `http_request_duration_seconds` with 3 routes and 10 buckets is 30 series an instance, plus sum and count. With 2 000 instances these are 60 000 series: buckets are the most common cause of a high number of series after bad labels.
- The rate must be taken before the sum, and the sum before the quantile: `histogram_quantile(0.95, sum by (le) (rate(x_bucket[5m])))`. The other order gives numbers that mean nothing.

## When to choose differently

A summary for a single process whose numbers are never combined. Structured histograms when the store supports them, because they remove the choice of limits.
