# One checksum from the gateway to the disk and back

Status: accepted

## Context

Disks return wrong bits without an error, memory flips, and network cards break checksums. Over years and petabytes this is certain to happen. Erasure coding repairs what is *known* to be
missing; it cannot tell by itself that a shard is wrong, and a wrong shard put into the calculation spoils all others.

## Options

| Option | Finds disk errors | Finds errors on the way | Cost |
|---|---|---|---|
| Trust the file system | only with one that has checksums | no | none |
| Checksum made and checked by the node | yes | no | one pass |
| **Checksum made by the gateway, stored with the shard and in the metadata** | yes | yes | one more pass; 24 bytes per stripe |
| Cryptographic hash | yes, also against attackers | yes | about ten times the processor time of CRC-32C |

## Decision

The gateway computes CRC-32C for each shard before sending. The node compares it before writing, stores it, and compares it at each read. The gateway keeps the same number in the stripe row and compares what
it receives. A rebuilt shard must have the original number too, otherwise it is not written. CRC-32C has an instruction in current processors, so its cost is not visible beside the network.

Damage is found in three ways:

1. **A read** hits it, gets the bytes from the other shards, and adds a repair task.
2. **The scrub** of each node reads all shards again and again at a limited rate (8 MB/s by default). Without it, damage in parity shards would stay hidden until they are needed.
3. **The audit** compares the metadata with the lists of the nodes: shards that should exist and do not, and the other way round.

Repairs run in the order of what the stripe can still lose. A task is a row; gateways take rows with `for update skip locked`, so two never take the same.

## Consequences

- A flipped bit costs one degraded read of some milliseconds. The smoke test flips a real bit in a real file and compares the answer.
- 3.8 TB at 8 MB/s take 5.5 days. Damage in a second and third shard of the same stripe within that time is what remains as a risk.
- The whole shard must be read to check it, so a range of 10 bytes reads 1 MiB from the disk. Checksums per 64 KiB would fix that and are the first thing to add for workloads with many small ranges.

## When to choose differently

- **If the store must prove to a customer that nobody changed the data:** SHA-256 per object, signed. CRC finds accidents, not attacks.
- **A file system with checksums and self-healing below:** the node's check is then double work, but the check on the way is still needed.
