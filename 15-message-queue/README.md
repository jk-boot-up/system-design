# Message queue

A distributed message queue, written by hand in plain Java 25: an append-only log on disk, a binary protocol, replication with an in-sync set and a high watermark, elections with epochs, and consumer groups that hand over
partitions without two readers. Producers, consumers, a load generator and a program that counts lost messages are included. No existing broker runs underneath.

| Read | |
|---|---|
| [Animation](design/walkthrough/index.html) | nine short stories, read aloud: how a message becomes safe, and what happens when machines die |
| [Design](design/README.md) · [Decisions](design/adr/README.md) · [Interview guide](design/16-interview-guide.md) | |
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) · [Measured results](tests/performance/results.md) | |

## Run it

```bash
./run.sh up                 # one controller, three brokers, a container with the tools
./run.sh demo               # order, groups, a killed leader, a frozen leader, what acks=1 can lose
./run.sh smoke              # the end-to-end journey with checks
./run.sh load               # throughput and percentiles
./run.sh test               # unit and in-process cluster tests; "test containers" adds killed and frozen processes
./run.sh down               # stop and delete the data
```

Try to break it yourself. In one terminal numbered messages go in; in another you do what you like to the brokers. At the end the whole topic is read and compared with what was confirmed:

```bash
docker compose -f deploy/compose/compose.yaml exec tools queue create mine --partitions 3
docker compose -f deploy/compose/compose.yaml exec tools queue trial mine --seconds 40
docker compose -f deploy/compose/compose.yaml kill -s KILL broker-2      # meanwhile, in another terminal
```

## What is where

```
15-message-queue/
├─ run.sh
├─ services/broker/         node, client library and command line in one build
│  └─ src/main/java/com/jkbootup/queue/
│     ├─ record/  log/      batch format; segments, sparse index, recovery, retention, compaction
│     ├─ net/               frames, limits, zero-copy, the handshake
│     ├─ cluster/           controller, journal, placement of copies
│     ├─ broker/            leader and follower, high watermark, in-sync set
│     ├─ group/             members, sticky assignment, positions
│     └─ client/  cli/      producer, consumer; tools, load generator, loss counter
├─ deploy/compose, deploy/k8s
├─ tests/e2e, tests/performance
└─ design/
```

Good places to start reading: `PartitionLog` (the log), `Replica` (what "committed" means), `ControllerState` (who may lead), `ConsumerGroup` (who may read).

## What runs on this computer and what does not

| | Here | Instead |
|---|---|---|
| One controller, three brokers, all failures in the demo | yes, 1.5 GB of memory limits | |
| Loss of a whole machine or a power cut | no: all brokers share one computer and one disk | `SIGKILL`, freezing, and a test that cuts the log file at every byte |
| The planned load: 185,000 messages per second, 111 MB/s, kept for 7 days | no: 50 TB for three copies | a fixed rate of 20,000 per second and full speed for some seconds, with size-limited retention |
| Zones with real distance | no: the round trip here is far below 1 ms, between zones about 1 ms | zones are only names; they steer where copies are placed |
| Thousands of partitions | not useful: each wants files and index memory, and three brokers of 320 MB are small | 6 partitions; the arithmetic is in [capacity](design/14-capacity-and-performance.md) |
| Kubernetes | files are complete and render; not applied to a cluster here | the compose stack |
