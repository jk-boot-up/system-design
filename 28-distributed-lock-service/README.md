# Distributed lock service

Many programs on many machines, and one question: who may do this now? Five small nodes keep a table of locks through **Raft written by hand**, take
locks back from clients that disappear, and give every holder a **fencing token**. The demo freezes a real worker at the worst moment and shows thirty
pieces of stock disappear, and then shows the one comparison in the store that prevents it.

Java 25 on the plain JDK, PostgreSQL 18 as the protected store, Redis 8 only to compare with.

| Read | |
|---|---|
| [Animated walkthrough](design/walkthrough/index.html) | Nine scenes, read aloud: a lock, a queue, a frozen worker, an election, a cut network |
| [Interview guide](design/16-interview-guide.md) | Questions to ask, a 45-minute plan, deep dives with answers |
| [Specification](design/SPEC.md) · [All documents](design/README.md) · [Decision records](design/adr/README.md) | What it promises, how it is built, why this way |
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) · [Load test results](tests/performance/results.md) | What was run, what it needs, how quick it is |

## Run it

```bash
./run.sh up        # builds and starts five nodes and PostgreSQL; then open http://127.0.0.1:21801/
./run.sh demo      # one holder, a queue, a killed leader, a frozen worker without and with fencing
./run.sh test      # unit, simulator, container and end-to-end tests
./run.sh load      # about a minute of load, then the leader is killed under load
./run.sh compare   # the same work on a Redis key, a PostgreSQL row and this service
./run.sh down      # stops everything and deletes its volumes
```

Try it by hand:

```bash
H='Authorization: Bearer local-operations-token'; N=http://127.0.0.1:21801      # take the leader's address from the page
curl -X PUT  -H "$H" $N/v1/sessions/my-own-session-0001 -d '{"owner":"me","ttlMs":30000}'
curl -X POST -H "$H" $N/v1/locks/demo/acquire -d '{"session":"my-own-session-0001","request":1}'
curl -N -H "$H" "$N/v1/watch?prefix=demo&after=0"                                # wait 30 seconds and watch the lease end
```

## What is inside

```
28-distributed-lock-service/
├─ run.sh                    the one command
├─ services/lock-node/       raft · table · core (pure Java) · disk · net · http · node
├─ services/lock-client/     client library, worker, load test, Redis and PostgreSQL locks to compare
├─ deploy/compose, k8s       five nodes here; StatefulSet over three zones there
├─ tests/e2e                 smoke test, frozen worker
├─ tests/performance         measured results
└─ design/                   documents, decision records, walkthrough
```

Three ideas to look for in the code:

1. **The core has no clock, thread, file or socket.** So the very same classes run in a simulator, where one seed replays crashes, cuts and frozen clients exactly.
   Rules are checked after every event (`RandomHistoriesTest`).
2. **Nothing is promised before the disk has it.** `RaftNode.flush()` is the safety argument in thirty lines.
3. **The token is shown when reading, not only when writing** (`StockStore.claim`). The test `theNewHolderMustShowItsTokenAlreadyWhenItReads` shows what happens
   otherwise.

## What runs on this computer and what does not

Everything above runs in at most 1.4 GB of container memory: 5 × 192 MB for the nodes, 128 MB for PostgreSQL, and up to 304 MB for the tools while they
work. These things do not:

| What | Why not here | What stands in for it |
|---|---|---|
| Five machines in three zones | There is one machine; all five nodes share its disk and its power | Five containers with their own volumes, which are killed, frozen and unplugged; `deploy/k8s` for the real thing |
| Loss of a disk block, a power cut in the middle of a write | A container that is killed keeps what the system has cached | Files that tests cut off and damage; a simulated disk that forgets whatever was not synced |
| 50,000 clients that renew 15,000 times a second | The load generator would need more of the processor than the five nodes it measures | 128 clients, and arithmetic in [document 14](design/14-capacity-and-performance.md) |
| Several regions | Every change would cost the distance, 30 to 150 ms | The simulator delays messages by up to about 150 ms |
| The Kubernetes files on a cluster | A cluster with three zones does not fit beside this stack in 8 GB | Both overlays are rendered and checked |

Host ports: 21801 to 21805 and 21832, only on 127.0.0.1.
