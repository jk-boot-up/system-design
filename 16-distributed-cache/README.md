# Distributed cache

Finished answers in memory, spread over many machines, so that a database that can do thousands of queries per second can stand behind a million reads. Written by hand, to show what is inside: eviction that a report cannot empty, a hash ring, copies, a vote on who is alive, and a client library that keeps a crowd away from the database.

Java 25. The cache node is plain JDK and speaks the Redis protocol; the catalogue in front of PostgreSQL 18 uses Spring Boot 4.2.

| Watch, read, look up | |
|---|---|
| [Animated walkthrough](design/walkthrough/index.html) | Ten stories, read aloud: a crowd at a missing key, a dead node, a node that is cut off |
| [Specification](design/SPEC.md) · [all design documents](design/README.md) | What it promises, how it is built, what it was measured at |
| [Decision records](design/adr/README.md) | Ten times "why this and not that", with numbers |
| [Interview guide](design/16-interview-guide.md) | The 45-minute version |
| [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | What was really run |

## Run it
```bash
./run.sh up          # three cache nodes, two catalogue services, PostgreSQL: 1.6 GB
./run.sh demo        # the story in your terminal: a stampede, a hot key, a killed node, a bigger cluster
tests/e2e/smoke.sh   # the same things, checked
./run.sh load        # load, also while a node dies
./run.sh down
```
Without Docker: `./run.sh bench` compares the eviction policies on the same traces, and `services/test.sh` runs the tests with real nodes in one process.

Try it by hand:
```bash
curl -i  http://127.0.0.1:20621/api/v1/products/42            # look at the header X-Cache, twice
curl -s  http://127.0.0.1:20622/api/v1/products/42/location   # its owner and its copy
curl -s  http://127.0.0.1:20611/cluster                       # the cluster as cache-1 sees it
docker kill distributed-cache-cache-2-1                       # and ask again
```

## The five ideas
1. **Losing a value is cheap, serving a wrong one is expensive.** So sets are not waited for, and deletes are.
2. **The copy lives on the next node of the ring.** When a node dies, the holder of the copy is the new owner. Nothing has to move first.
3. **A miss gives one caller a token.** That stops the crowd, and it stops the slow reader who brings an old value.
4. **A node that hears no majority is silent** 200 ms before the others can give its keys away.
5. **One hot key is not solved with more nodes**, but with one second of memory inside each process.

## What is in the folder
```
services/cache-client    the library: ring, cluster map, protocol, leases, near cache, early refresh
services/cache-node      the node: store, eviction policies, timer wheel, membership, copies, moves
services/catalog-api     products in PostgreSQL behind the cache; the relay that repeats deletes
deploy/compose           the local stack, and a yardstick beside Redis
deploy/k8s               StatefulSet, network policies, overlays for dev and prod
deploy/observability     alert rules
tests/e2e, performance   the smoke test and the measured results
```

## What runs on this computer and what does not
| What | Here | Why not, and what stands in for it |
|---|---|---|
| Three to four nodes, copies, failover, growth | Yes | Each node has 64 MB for entries, enough to see eviction |
| One million reads per second | No | One machine with 8 cores also runs the clients and the database. Document 14 measures one node and calculates the rest |
| 24 nodes with 6 GB each | No | 288 GB of memory. The Kubernetes files describe it, and `overlays/prod` renders; it was not applied to a cluster |
| A network that is cut in the middle | In simulation | `MembershipTest` plays 120 random histories with lost messages and one-way cuts in virtual time. On the stack only whole nodes are killed |
| Availability zones | No | One machine is one zone. The spread is written down in the StatefulSet |
| Encryption between nodes | Not built | See the gaps in [document 12](design/12-security-design.md) |

## Known weaknesses
Votes are kept in memory, so the agreement relies on time after a restart. The window of the eviction policy does not adapt, and plain LRU is better when popularity shifts fast. Nodes and applications share one password. For production take Redis or Valkey for the nodes; the ideas in the client library are the part to take along.

Ports 20600–20699: nodes 20601–20604, their admin ports 20611–20614, catalogue 20621 and 20622, PostgreSQL 20632.
