# 11 System, modules, processes

## System

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--system.dark.svg">
  <img alt="System diagram" src="diagrams/system-module-service-diagrams--system.light.svg">
</picture>

## Packages

One jar, `services/broker`, holds the node, the client library and the command line. Arrows mean "uses".

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--packages.dark.svg">
  <img alt="Packages diagram" src="diagrams/system-module-service-diagrams--packages.light.svg">
</picture>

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

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/system-module-service-diagrams--threads-of-a-broker.dark.svg">
  <img alt="Threads of a broker diagram" src="diagrams/system-module-service-diagrams--threads-of-a-broker.light.svg">
</picture>

Readers and writers are virtual threads, so ten thousand connections are ten thousand simple loops. The few threads that always run are ordinary ones.
