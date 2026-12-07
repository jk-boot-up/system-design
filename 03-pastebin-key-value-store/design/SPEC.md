# Pastebin and key-value store: specification

| | |
|---|---|
| Status | Draft 1 |
| Scope | A highly available replicated key-value store; a pastebin on top |
| Stack | Java 25, Spring Boot 4.2; Kubernetes StatefulSet |

## 1. Problem
Store small blobs (pastes) addressed by key, survive node failures without downtime, and let the operator choose, per cluster,
between **consistency** and **availability** when the network or nodes fail (CAP). The pastebin is the user-facing application;
the key-value store is the part that teaches partitioning, replication and quorums.

## 2. Requirements
### 2.1 Functional
| ID | Requirement |
|---|---|
| F1 | Store, read and delete values by key; values expire after an optional time to live. |
| F2 | Any node accepts any request and coordinates the replicas (no leader, no single point of failure). |
| F3 | Keys are partitioned across nodes by consistent hashing with virtual nodes; each key lives on N replicas. |
| F4 | Tunable consistency: read quorum R, write quorum W, strict or sloppy. |
| F5 | Concurrent conflicting writes are detected (vector clocks) and returned as siblings, never silently lost. |
| F6 | Pastebin: create a paste (content, language, expiry), read it (JSON and raw text), delete it with a one-time token. |
### 2.2 Non-functional
| ID | Requirement |
|---|---|
| N1 | With N=3, R=2, W=2 the cluster serves reads and writes with any one replica of a key down. |
| N2 | Reads and writes are never wrong silently: when a quorum cannot be reached the answer is 503, not a guess. |
| N3 | A returning node catches up on its own (hinted handoff, read repair). |
| N4 | Paste creation p99 under 100 ms, read p99 under 50 ms inside the cluster (design target; see 14). |
| N5 | Pastes are rendered inert: raw text is `text/plain` with `nosniff` and a sandbox CSP. |
### 2.3 Out of scope (version 1)
Accounts, private/password pastes, syntax highlighting (a front end's job), full-text search, multi-region.

## 3. Capacity estimates
| Quantity | Value | Derivation |
|---|---|---|
| New pastes | 5 M/day, 58/s average, 300/s peak | assumption |
| Reads | 10 : 1, so 580/s average, 3,000/s peak | assumption |
| Average paste | 10 KB (cap 512 KiB) | assumption |
| Live pastes | 7-day default expiry: about 35 M | 5 M × 7 |
| Raw data | 350 GB; × N=3 replicas = about 1 TB | 35 M × 10 KB × 3 |
| Nodes | 5 nodes of 400 GB each (the data must fit in memory today, see ADR 0005: 64 GB RAM would hold about 6 M pastes per node) | |
Because the store is in memory in version 1 the real limit today is memory, not disk; this is the main reason persistence is the first open item.

## 4. Architecture
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>

### 4.1 Partitioning: consistent hashing
64-bit SHA-256 prefix; each node owns 128 virtual points. A key's replicas are the first N distinct nodes clockwise. Adding a node
moves about 1/N of the keys, and only to the new node (tested). Virtual nodes keep each node within 25 % of its fair share (tested).

### 4.2 Replication and quorums
Write to all N replicas, succeed on W acks. Read from all N, succeed on R answers. R + W > N makes a read quorum overlap every write
quorum. **Strict** quorum: only real replicas count. **Sloppy** quorum (default): when replicas are down, stand-in nodes further
round the ring hold the write as a *hint* and count toward W, so writes stay available; the overlap guarantee returns once the
hints are delivered. This is the consistency-for-availability trade, one switch (`kv.sloppy-quorum`).

### 4.3 Versions and conflicts
Every write carries a vector clock (one counter per coordinating node). A version superseded by another is dropped; concurrent
versions are kept as siblings and returned together with an opaque `context`. A client merges and writes back with that context,
which collapses the siblings. Tombstones make deletes win over stale copies.

### 4.4 Repair
* **Hinted handoff:** stand-ins retry delivery every 2 s until the target answers (bounded queue, 100,000 hints).
* **Read repair:** a read that sees a replica missing a version writes it there.
* **Anti-entropy (Merkle trees):** not built; hints and read repair do not cover a key nobody reads after a hint was dropped.

## 5. Flows
**Write.** Client → paste-service → any kv node (coordinator) → N replicas in parallel (500 ms timeout) → hints to stand-ins for the
ones that failed → 200 if acks + counted hints ≥ W, else 503 `QUORUM_NOT_REACHED`.
**Read.** coordinator asks the N replicas → ≥ R answers → merge, drop superseded → repair stale replicas → 200 with siblings and context.
**Create paste.** paste-service generates a 12-character Base62 id (unguessable), stores JSON under `paste:{id}` with the TTL, returns id and a one-time delete token (only its SHA-256 is stored).

## 6. Failure modes
| Failure | Effect | Mitigation |
|---|---|---|
| One replica down | none visible (R=2, W=2) | hints, read repair |
| Two replicas down | reads 503; writes accepted only sloppily | honest 503, `Retry-After` |
| Network partition | both sides may accept writes (sloppy) | vector clocks surface siblings |
| Node restarts | its memory is empty | other replicas + repair; **all** replicas lost together = data lost (ADR 0005) |
| Hint store full | hint dropped | read repair |
| Clock skew | none: ordering uses vector clocks, wall clock only for TTL | |

## 7. Operations
Static membership (config lists every node); change it with a rolling restart. Metrics: `kv_hints_pending`, `kv_keys`, hint
deliveries, purges. The internal API is guarded by a shared token and a network policy.
