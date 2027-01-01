# Unique identifier generator

Many processes create objects at the same moment, and each object needs a name that nobody else has. This system gives out such names from several nodes, without asking
anybody at the moment of creation: 64-bit Snowflake identifiers, UUIDs of version 7, short numbers from ranges, and codes that hide what an identifier would tell.

The counting is easy. What this repository is about is the rest: **who may use a worker number when clocks are wrong and processes freeze.** The answer here is to reserve
identifier *time* in the database before using it. A wrong clock can then stop a node, but it cannot create a duplicate.

Java 25 · Spring Boot 4.2 · PostgreSQL 18 · plain Java for the core

| Start here | |
|---|---|
| [Animation](design/walkthrough/index.html) | The design in motion, read aloud by Amy |
| [Interview guide](design/16-interview-guide.md) | Forty-five minutes, with questions and answers |
| [Design documents](design/README.md) · [Decision records](design/adr/README.md) | How it works, and why this and not that |
| [Capacity and performance](design/14-capacity-and-performance.md) · [Results](tests/performance/results.md) | Arithmetic and measured numbers |
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | What was really run; what you need |

## Run it
```
./run.sh up          PostgreSQL and two nodes, at most 896 MB
./run.sh demo        the story in the terminal, about a minute
./run.sh test        all tests, and the smoke test if the stack is up
./run.sh load        one minute of load on both nodes
./run.sh bench       cost of one identifier inside the process
./run.sh locality    what each kind of key costs in a PostgreSQL index
./run.sh down        removes everything
```

Try it by hand:
```
curl -X POST 'http://127.0.0.1:20781/v1/ids/snowflake?count=3'
curl http://127.0.0.1:20781/v1/node
curl -X POST 'http://127.0.0.1:20781/v1/lab/clock?offsetMs=-5000'      # set the node's clock back, then ask again
```

## Which kind for what
| Kind | Bits | Ordered | Needs | Take it for |
|---|---|---|---|---|
| Snowflake | 64 | By time, exactly inside a node | A worker number, renewed every ten seconds | Primary keys of large tables |
| UUID version 7 | 128 | By time, exactly inside a node | Nothing | Data made offline or merged with foreign data |
| Number series | small | Only inside a node | A range from the database | Order numbers, customer numbers |
| Public code | 14 characters | No | A secret key | Links and letters |

## What to look at in the code
| File | Why |
|---|---|
| [WorkerWindow.java](services/id-service/src/main/java/com/jkbootup/ids/core/WorkerWindow.java) | The heart: one atomic number, one comparison with the end of the window |
| [PostgresLeaseStore.java](services/id-service/src/main/java/com/jkbootup/ids/lease/PostgresLeaseStore.java) | Three statements that keep the promise |
| [ClusterSimulationTest.java](services/id-service/src/test/java/com/jkbootup/ids/lease/ClusterSimulationTest.java) | Clocks jump, nodes freeze, answers get lost; and the usual lease is shown to fail |
| [LocalityBenchmark.java](services/id-service/src/bench/java/com/jkbootup/ids/bench/LocalityBenchmark.java) | Six kinds of key, one table each |

## What runs on this computer and what does not
Everything in this folder runs on 8 GB of memory and 8 cores, except:

| Not here | Why not | What stands in for it |
|---|---|---|
| Hundreds of nodes | 320 MB each: ten nodes already need 3.2 GB of the 4 GB that Docker has | Two real nodes; five simulated ones that fight for three worker numbers; a hundred parallel acquisitions in `PostgresIT` |
| Several regions | It needs distance: 80 ms between continents, against 0.1 ms here | The plan in [capacity](design/14-capacity-and-performance.md): two worker bits for the region, a table for each |
| A synchronous standby and a failover | A second PostgreSQL would fit, but two on one disk prove nothing about losing a disk | Required in [decision 0004](design/adr/0004-postgresql-keeps-the-leases.md) and in the Kubernetes files. **A failover was not tested** |
| An index of a billion rows | 1,000,000,000 × about 100 bytes = 100 GB, and days of loading | Two million rows with a cache of 32 MB, so that the index of random UUIDs is larger than the cache, as it is in a large table |
| A real clock step | It would change the time of your whole computer | Each node can shift its own clock (`IDS_LAB=true`) |
| Kubernetes | A cluster beside the stack does not fit into the memory budget | The files are rendered and checked, not applied |
