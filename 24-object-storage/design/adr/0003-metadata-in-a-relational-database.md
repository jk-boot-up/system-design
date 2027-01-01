# Metadata in one relational database

Status: accepted

## Context

The bytes are large and never change; the names are small and change all the time. After a successful PUT, a GET and a listing through any gateway must
show the new object. Several rows must change together: the old version ends, the new one starts, the old bytes become garbage, an event is written.

## Options

| Option | Read after write | Listing by prefix | Conditional write | Cost |
|---|---|---|---|---|
| Metadata beside the shards on the nodes | needs a quorum read | ask all nodes and merge | hard | no single point, much more code |
| Eventually consistent key-value store | sometimes old | often old, or not ordered | not possible safely | cheap to scale |
| **PostgreSQL, data apart from it** | always | index range scan | row and lock in the transaction | one primary limits the writes |
| Distributed SQL with ranges | always | range scan over shards | yes | 2 to 3 network rounds per commit; heavy to run locally |

## Decision

PostgreSQL holds buckets, versions, parts, stripes, uploads, and the lists of work for repair and cleaning. The order of a write is fixed:

1. Insert a blob row with the state `PENDING`.
2. Store the shards on the nodes, and wait until they are on disk.
3. In one transaction: lock the key, make the blob `LIVE`, insert stripes and version, retire the old version, write the event.

A reader sees the state before step 3 or after it. A crash leaves at worst a `PENDING` blob, which the cleaner removes after its time to live.

## Consequences

- Strong consistency for reads, listings and conditional writes comes from one place and needs no protocol of our own.
- 4 MiB of data cost one stripe row of about 150 bytes: 1 PB of user data is about 250 million rows, or 40 GB with its key; the GIN index comes on top.
- Commits per second are limited by one primary. [Capacity](../14-capacity-and-performance.md) shows when this is reached.
- If PostgreSQL is down, nothing can be read either, although the bytes are fine. Production needs a synchronous standby.

## When to choose differently

- **Above roughly ten thousand commits per second, or billions of versions:** split by bucket and key range. The transaction touches only one bucket and one key, so it
  stays inside one shard. The `PENDING` protocol does not change.
- **If old listings are acceptable** and cost is everything: a key-value store with a later index. S3 itself worked like this for its listings and moved to
  strong consistency, because applications kept building their own workarounds.
