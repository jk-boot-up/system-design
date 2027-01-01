# Specification

An object store keeps named blobs of bytes: photos, videos, backups, build results. A client puts an object under a key in a bucket, and gets it back by that key over HTTP. Objects are written as a
whole and never changed in place. The store must not lose them.

## What it must do

| Requirement | How it shows |
|---|---|
| Buckets | create, list, delete when empty; each has one owner |
| Objects from 0 bytes to 5 GiB in one request, larger ones in parts | PUT, GET, HEAD, DELETE; keys up to 1,024 bytes of UTF-8 |
| Ranges | one byte range per request, answered with 206 |
| Listing | by prefix, in byte order, with folders through a delimiter, in pages |
| Multipart upload | parts in any order and in parallel, a part may be sent again, complete is idempotent, abort cleans up |
| Conditional requests | create only if absent, replace only a known version, 304 for an unchanged object |
| Versions | optional per bucket; a delete then hides and does not destroy |
| Links | a signed address that opens one object for a limited time |
| Change feed | who created or deleted what, readable from any position |
| Operations | drain a node, scrub, compact, audit; see where the shards of an object lie |

Not in scope: access lists with many principals, copy on the server, life-cycle rules, encryption with customer keys, several regions. The [interview guide](16-interview-guide.md) says how each of them
would fit in.

## What it must promise

- **Durability.** A confirmed object survives the loss of any one storage node at once, and of any two as soon as all shards are written, normally in the same moment. Lost shards are rebuilt without a person.
- **Consistency.** After a confirmed write or delete, every later GET, HEAD and listing through any gateway shows it. Two writers of one key: the one that commits last wins; with conditions, exactly one wins.
- **Correct bytes or an error.** Damaged data is never delivered. If an error occurs after the answer began, the connection breaks, so the client counts fewer bytes than announced.
- **Availability.** Reads and writes go on with any two of seven storage nodes down, and with any gateway down.
- **Repeating is safe.** Each write can be sent again after a lost answer. On a bucket with versions, the header `Idempotency-Key` prevents a second version.

## Architecture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/spec--architecture.dark.svg">
  <img alt="Architecture diagram" src="diagrams/spec--architecture.light.svg">
</picture>

Gateways hold no state between requests. PostgreSQL knows names and places, never bytes. A storage node knows shards, never names. Maintenance runs in the gateway image; locally both gateways do it,
in production a deployment of its own.

## Numbers that shape the design

| Value | Setting | Reason |
|---|---|---|
| Stripe | 4 MiB | 4 shards of 1 MiB: large enough that moving the bytes takes longer than starting the request, small enough that 6 MiB of buffer per stripe fit many times |
| Code | 4 data + 2 parity | survives two losses at 1.5 times the disk ([decision](adr/0001-erasure-coding-and-copies.md)) |
| Small limit | 128 KiB | below it, three full copies |
| Write quorum | k + 1 | no confirmed write hangs on a single disk ([decision](adr/0005-write-quorum.md)) |
| Shards per zone | at most 2 for 4+2, 1 for copies | a zone may fail as a whole |
| Down, lost | 5 s, 15 min (locally 4 s, 20 s) | most silent nodes come back; copying their data at once would be waste |
| Hedge | 300 ms | a slow shard is replaced by calculation and not waited for |
| Delete grace | 5 min (locally 10 s) | readers of the old version may finish |
| Buffers per gateway | 64 MiB of 176 MiB heap | then new requests wait up to 5 s, and are then told to slow down |

## Rules that must always hold

These are the invariants. Tests check each one.

1. A version that a reader can see points only to blobs that are `LIVE`, and each stripe of them had at least k + 1 shards on disk when it was committed.
2. The shards of a stripe lie on different nodes.
3. For each key at most one version is the latest. A unique index enforces it.
4. A shard name never gets other content. A put with other bytes is refused; a repair must produce the original checksum.
5. A deleted shard does not come back, not after a restart and not after a compaction.
6. For each shard that should exist and does not, there is a repair task, at the latest after the next audit.
7. For each shard that exists and should not, there is a cleaning task, a running upload or repair, or the next audit removes it.

## Failure cases

| What fails | What the caller sees | What happens then |
|---|---|---|
| Storage node during a write | nothing; a spare takes the shard | the node is doubted for 3 s |
| Storage node during a read | some milliseconds more | the shard is computed from four others |
| Node for longer than the limit | nothing | its shards are rebuilt on other nodes, the weakest stripes first |
| More than two nodes at once | writes fail with 503, some reads too | no rebuild starts: this looks like a network failure |
| One bit on a disk | nothing | found by read or scrub, and healed in place |
| Gateway in the middle of an upload | the connection breaks; the client sends again | the `PENDING` blob is cleaned up |
| Client in the middle of an upload | – | "incomplete body"; the blob is abandoned at once |
| PostgreSQL | 503 for everything | nothing is lost; the stateless parts wait |
| A restarted node gets the address of another one | nothing | each call names the node it means; the wrong one answers 421 and counts as no answer |
| Disk full | the node answers 507; other nodes take the shard | above 95% it gets no new shards |

## How it is accepted

- Unit tests of the code, the volume store, placement, listing, signatures and the durability model; the last one is compared with a simulation.
- Integration tests on a real PostgreSQL with nodes that fail on command.
- `tests/e2e/smoke.sh`: damages a real file, stops and kills real containers, and compares every byte.
- `tests/performance/LoadTest.java`: throughput and latency, also with a node stopped. Results are in [Capacity and performance](14-capacity-and-performance.md).
