# Plain JDK for the node, Spring for the gateway, the code by hand

Status: accepted

## Context

The stack must run on a computer with 8 GB, in at most 2.2 GB. Showing the loss and the rebuild of a node needs at least seven nodes. The erasure code is the heart of the problem, so it
should be readable here and not hidden in a library.

## Options

| Storage node | Memory limit for seven | Remark |
|---|---|---|
| Spring Boot | 7 × 256 MB = 1.8 GB | nothing left for the rest |
| Netty | 7 × 144 MB | fast, but buffers that must be released by hand |
| **HTTP server of the JDK with virtual threads** | 7 × 144 MB = 1.0 GB | no dependency; one simple thread per request |
| An existing store (MinIO, Ceph) | 7 × 256 MB and more | it would *be* the answer instead of showing it |

| Erasure code | Speed | Remark |
|---|---|---|
| Native library with vector instructions | several GB/s per core | a binary per processor type |
| Vector API of Java | near native | still an incubating module that needs a flag |
| **Tables in plain Java** | see the numbers in [Capacity](../14-capacity-and-performance.md) | 100 lines, runs everywhere |

## Decision

The storage node uses only the JDK. The gateway uses Spring Boot 4.2 for validation, transactions, health and metrics, where these cost code and not only memory. `ReedSolomon` and `GaloisField` are
written by hand with a multiplication table of 64 KiB; the loop works on blocks of 8 KiB so that the data stays in the processor's cache.

## Consequences

- A node starts in about a second and has no third-party code to patch.
- The code runs on one core per stripe. It is faster than what one gateway gets through the network here, so it is not the bottleneck; the measured numbers show it.
- Node and gateway share no library. They agree on a small HTTP contract, which the stack test checks with both real sides.

## When to choose differently

- **Gateways with 25 Gbit/s:** 3 GB/s per direction. Table lookups would then eat several cores; use a native library or the Vector API behind the same two methods.
- **A node with fast disks for thousands of small reads per second:** Netty or a similar server, and `sendfile` for data that needs no check.
