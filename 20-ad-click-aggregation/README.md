# Ad click aggregation

Advertisers pay for clicks, so each click has to be counted once: not twice after a crash, not zero times because a phone was offline, and not at all if a program made it. This folder counts clicks per ad and minute from a Kafka log,
shows them within a second or two, says exactly when a minute is final, and corrects the bill later from the raw log.

Java 25 · Kafka 4.1 · PostgreSQL 18 · Spring Boot 4.2 for the two web services, plain Java for the stream.

**See it move:** [animated walkthrough](design/walkthrough/index.html), read aloud.

## Run it

```bash
./run.sh up      # three services, Kafka and PostgreSQL; at most 1.9 GB of memory
./run.sh demo    # the story in the terminal: a copy, a crawler, a killed worker, an offline phone, a corrected bill
./run.sh load    # one minute of load, then: is every click counted exactly once?
./run.sh test    # unit tests, tests on real stores, smoke test
./run.sh down    # stop everything and delete its data
```

[Prerequisites](PREREQUISITES.md) · [Status: what was run and what was not](STATUS.md)

## What to look at first

| If you want to know | Read |
|---|---|
| why a crash cannot count twice | `CheckpointStore.save`, and [ADR 0002](design/adr/0002-position-and-counts-in-one-transaction.md) |
| when a minute is over | `PartitionAggregator.accept`, and [ADR 0003](design/adr/0003-watermark-delay.md) |
| how one very hot ad is handled | `SplitPlanner`, `SplitTable`, and [ADR 0004](design/adr/0004-split-hot-ads-by-impression-time.md) |
| how old bills are corrected | `Recount`, `ReplayStore.publish`, and [ADR 0006](design/adr/0006-replay-with-the-same-rules.md) |
| the whole design | [design documents](design/README.md), beginning with the [high-level design](design/01-high-level-design.md) |
| how to talk about it for 45 minutes | [interview guide](design/16-interview-guide.md) |

## Layout

```
20-ad-click-aggregation/
├─ run.sh                       the one command
├─ services/click-collector     HTTP to Kafka: signature, pseudonyms, routing, spill file
├─ services/click-aggregator    core/ the algorithms · stream/ the worker · replay/ the recount · store/ PostgreSQL
├─ services/report-api          counts, bills, reasons, replays; reads only
├─ tests/e2e                    smoke test and its tools
├─ tests/performance            load test and results
├─ deploy/compose, deploy/k8s   local stack; Kubernetes base with dev and prod
└─ design                       specification, diagrams, decisions, animation
```

Ports on 127.0.0.1: collector 21080, reports 21081, workers 21082 and 21083 (metrics, `/hot`), PostgreSQL 21032, Kafka 21092.

## What runs on this computer and what does not

| | Runs here | Why, and what stands in |
|---|---|---|
| The whole path with two workers, crash, outage and replay | yes | – |
| 10,000 clicks per second for a minute | yes | see [results](tests/performance/results.md) |
| A billion clicks a day | the rate yes, the storage no | a peak of 58,000 clicks per second needs about 6 brokers; 7 days with 3 copies are 5 TB. The arithmetic is in [capacity](design/14-capacity-and-performance.md) |
| Kafka with 3 brokers and 3 copies | no | each broker needs about 600 MB, and the stack would not fit into 2.2 GB. One broker stands in; the manifests ask for 3 copies, 2 of them in sync. So the loss of a broker is not tested here |
| 64 partitions, 8 workers | no | they would run, but 4 processor cores would measure only themselves. 8 partitions and 2 workers show the same behaviour |
| The Kubernetes manifests | rendered only | a cluster beside this stack does not fit into the memory |
| An ad server and a shop | no | the endpoint `/v1/dev/impressions` signs links; the redirect goes to an address that does not exist |
| Raw data for years | no | Kafka keeps 7 days. Older corrections need the raw log in object storage, which is described but not built |
