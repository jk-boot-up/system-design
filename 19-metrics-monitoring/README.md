# Metrics and monitoring

A time-series store written by hand, with everything around it that makes it a monitoring system: a scraper, a query language, alert rules, and a router that turns many alerts into one message. It answers how a million changing numbers are kept in a few bytes each, how they are found again, and how the right person is woken exactly once.

**Look first:** the [animated walkthrough](design/walkthrough/index.html) (9 scenarios, read aloud). Then the [design documents](design/README.md), the [decisions](design/adr/README.md) and the [interview guide](design/16-interview-guide.md).

## What is inside

| Service | What it does | By hand |
|---|---|---|
| [`metrics-server`](services/metrics-server) | scrapes, stores, answers queries, evaluates rules | Gorilla-style chunks, write-ahead log, immutable blocks, inverted index, merging, coarse copies, a PromQL subset |
| [`alert-router`](services/alert-router) | removes doubles, groups, silences, delivers with retries | grouping and delivery with keys that make repeats harmless |
| [`demo-shop`](services/demo-shop) | a shop to watch and to break, 20 made-up machines, a pager | |

## Run it

You need Docker; for the tests also JDK 25. See [PREREQUISITES](PREREQUISITES.md).

```
./run.sh up       # builds and starts four containers, about 1.2 GB at most
./run.sh demo     # tells the story in the terminal: an alert, an explosion of labels, a killed server
./run.sh test     # unit tests, container tests, smoke test on the stack
./run.sh load     # one minute of pushes and graphs against one server
./run.sh bench    # what a sample costs in bytes and microseconds
./run.sh down     # stops everything and removes its volumes
```

Then open http://127.0.0.1:20900 : graphs, alerts, targets, and the blocks on the disk. Break the shop and watch:

```
curl -X POST 'http://127.0.0.1:20903/faults?errorRate=0.3'      # after about 15 s an alert fires
curl -X POST 'http://127.0.0.1:20903/faults?latencyMs=800'      # slow checkouts
curl -X POST 'http://127.0.0.1:20903/faults?clear'
```

## Measured here

| What | Result |
|---|---|
| Bytes a sample: constant, counter, gauge | 0.42, 2.23, 6.08 (16 without compression) |
| Against PostgreSQL with the same samples | @OURB@ bytes instead of @PGB@ |
| Against Prometheus with the same samples | @PROMQ@ queries, @PROMN@ numbers, no difference |
| Appending in one thread | 2.8 million samples a second |
| Over HTTP, with graphs being drawn | @LOADS@ samples a second, push p99 @PUSH99@ ms |
| 90 days of 10 series | 196 ms raw, 6 ms from hourly windows |

How, on which machine, and what limits them: [results](tests/performance/results.md).

## What runs on this computer and what does not

| What | Here | Why not, and what stands in for it |
|---|---|---|
| Two servers, router, targets, all failures | runs | |
| 20 machines with 500 series | runs | 2 000 real targets need 2 000 processes; one process plays the machines |
| A million active series in one server | not in the stack | they need about 2.6 GB of heap at 2 600 bytes each, and the containers have 384 MB. The benchmark holds 100 000 series; the index alone is measured with a million |
| Blocks of two hours, history of years | shortened | two hours are too long to wait. The stack uses two minutes; the benchmark writes 90 days with a pretended clock and the production settings |
| Ten pairs of servers and a query layer over them | not built | it takes more memory than there is, and teaches little in one place; described in [14](design/14-capacity-and-performance.md) |
| Kubernetes | rendered only | the manifests are complete; a cluster beside the stack does not fit into 4 GB of Docker memory |
| A power cut | simulated | the log is cut at every byte in a test. That a disk keeps what was forced cannot be tested without pulling the plug |

## Where to read the code

Start with `Tsdb` (what a store does), then `XorChunk` (bits), `Head` (one lock, log before memory), `BlockWriter` (complete or not there), `LabelIndex.select`, `Ranges.grown` (what a rate is), `AlertRule` and `Router`. The core uses only the JDK and is told the time, so the tests need no waiting.

State of the work: [STATUS](STATUS.md).
