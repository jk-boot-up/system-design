# Object storage

Buckets and objects over an interface in the shape of S3. Objects are cut into stripes, protected by a Reed–Solomon code written by hand, and spread over seven storage nodes in three zones. Two of the nodes may die:
reads and writes go on, and the lost shards are rebuilt. Names live in PostgreSQL, bytes in append-only volume files. Java 25, Spring Boot 4.2 for the gateway, only the JDK for the storage node.

| Read | |
|---|---|
| [Walkthrough with voice](design/walkthrough/index.html) | the system in motion: a write, a dead node, a flipped bit, a compaction |
| [Specification](design/SPEC.md) · [High-level design](design/01-high-level-design.md) | what it promises, and how |
| [Decision records](design/adr/README.md) | why this and not that, with numbers |
| [Capacity and performance](design/14-capacity-and-performance.md) | measured here, and the way to 100 times |
| [Interview guide](design/16-interview-guide.md) | the same in 45 minutes |
| [All design documents](design/README.md) · [Status](STATUS.md) · [Prerequisites](PREREQUISITES.md) | |

## Run it

```
./run.sh up       build and start: PostgreSQL, 7 storage nodes, 2 gateways (2.0 GB of memory limits)
./run.sh demo     a bit is flipped, two nodes die, one is rebuilt: the story in the terminal
./run.sh smoke    the same as a test, with every byte compared
./run.sh load     about 80 seconds of load, the last part with a node stopped
./run.sh test     unit and integration tests
./run.sh bench    the erasure code alone, on one core
./run.sh down     stop, and delete the data
```

Put your own file in, and look where it went:

```
s3() { curl -s --aws-sigv4 "aws:amz:us-east-1:s3" --user admin:admin-secret-only-for-local-use "$@"; }
s3 -X PUT http://localhost:21401/holiday
s3 -T photo.jpg http://localhost:21401/holiday/photo.jpg
s3 "http://localhost:21402/holiday"
s3 "http://localhost:21401/_admin/layout?bucket=holiday&key=photo.jpg"
```

## What is where

```
24-object-storage/
├─ services/object-gateway/   API, erasure code, placement, metadata, repair, audit
├─ services/storage-node/     volume files, index, checksums, scrub, compaction
├─ deploy/compose, deploy/k8s
├─ tests/e2e, tests/performance
└─ design/                    documents, decisions, walkthrough
```

Good places to start reading the code: `ReedSolomon`, `VolumeStore`, `BlobWriter`, `StripeReader`, `MetadataStore.commit`.

## What runs on this computer and what does not

| Runs here | |
|---|---|
| Everything in the design: coding, placement in zones, quorum, degraded reads, repair, scrub, compaction, uploads in parts, versions, links | in ten containers with 2,032 MB |

| Does not run here | Why not | What stands in for it |
|---|---|---|
| Independent disks and zones | seven nodes share one disk; if it dies, all is gone | the zones are names; the logic of losing one is real, the safety is not |
| Nodes with terabytes | one node of 3.8 TB needs 4 GB of memory for its index and buffers; nine need 36 GB, and this computer has 8 | 1 GB per node, volumes of 32 MB |
| The Kubernetes setup | nine storage pods with 4 GB each and three zones | manifests that are rendered and checked, never started here |
| Eleven nines, measured | one would have to watch billions of stripes for years | a model, compared with a simulation at high failure rates |
| Load beyond one computer | clients, gateways, nodes and database share the same cores | measured numbers with this limit named, and arithmetic from there |

Ports 21400 to 21499 on 127.0.0.1; the list is in [Deployment](design/03-deployment.md).
