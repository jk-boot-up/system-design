# 11 System, modules, processes

## System

```mermaid
flowchart TB
  subgraph apps[Applications]
    P[Producers] ~~~ C[Consumer groups]
  end
  subgraph cluster[message-queue]
    B1[broker 1<br>zone a] <--> B2[broker 2<br>zone b] <--> B3[broker 3<br>zone c]
    B1 <--> B3
    K[controller]
    B1 & B2 & B3 -->|heartbeat| K
  end
  M[Prometheus] -->|scrape| cluster
  P --> B1 & B2 & B3
  C --> B1 & B2 & B3
```

## Packages

One jar, `services/broker`, holds the node, the client library and the command line. Arrows mean "uses".

```mermaid
flowchart TD
  cli --> client & broker & cluster & admin
  admin --> broker
  broker --> group & cluster & log & net
  client --> net & cluster & record
  group --> cluster & net & record
  cluster --> log & net
  net --> log
  log --> record
```

| Package | Contents | Depends on the outside world? |
|---|---|---|
| `record` | batch format, varints, compression | no |
| `log` | segments, index, recovery, retention, compaction | disk, clock |
| `net` | frames, server, connection, secrets | network |
| `cluster` | view, controller, placement | `ControllerState` and `Placement`: no |
| `group` | membership, assignment, positions | `ConsumerGroup` and `StickyAssignor`: no |
| `broker` | replicas, fetchers, request handling | all of the above |
| `client` | producer, consumer | network |
| `admin` | HTTP, metrics | network |
| `cli` | node start, tools, load generator, loss counter | |

`net` knows `log` for one reason: an answer can contain a region of a file, and the server must hand exactly that to the kernel.

## Processes

| Process | How many | State | When it dies |
|---|---|---|---|
| broker | 3 or more | its replicas | its partitions get new leaders after one session |
| controller | 1 | the journal | messages flow; no elections, no new topics, no change of the in-sync sets |

## Threads of a broker

```mermaid
flowchart LR
  A[accept] --> R1[reader per connection] --> Q[queue of open answers] --> W1[writer per connection]
  H[heartbeat] ~~~ K[housekeeping: slow followers, retention, compaction]
  F[one fetcher per other broker]
```

Readers and writers are virtual threads, so ten thousand connections are ten thousand simple loops. The few threads that always run are ordinary ones.
