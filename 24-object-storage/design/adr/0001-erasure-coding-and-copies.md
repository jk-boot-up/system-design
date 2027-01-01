# Erasure coding for large data, copies for small

Status: accepted

## Context

Disk is the main cost of an object store. The data must survive the loss of any two storage nodes at the same time: one may be down for maintenance when
another one breaks. There are two ways to survive losses: store whole copies, or cut the data into k pieces and compute m extra pieces from which any missing
ones can be calculated.

## Options

The last two columns use the model in `DurabilityModel` with 2% of disks failing in a year and 6 hours to rebuild. "Nines" is the negative logarithm of the
probability to lose one stripe in one year.

| Scheme | Disk per byte | Losses survived | Nodes for a read of one full stripe | Bytes read to rebuild one lost shard of 1 MiB | Loss of a stripe in a year | Nines |
|---|---|---|---|---|---|---|
| One copy | 1 | 0 | 1 | impossible | 2.0 × 10⁻² | 1.7 |
| Two copies | 2 | 1 | 1 | 1 MiB | 5.5 × 10⁻⁷ | 6.3 |
| Three copies (1+2) | 3 | 2 | 1 | 1 MiB | 1.1 × 10⁻¹¹ | 11.0 |
| **4+2** | **1.5** | **2** | 4 | 4 MiB | 2.3 × 10⁻¹⁰ | 9.6 |
| 6+3 | 1.5 | 3 | 6 | 6 MiB | 2.6 × 10⁻¹⁴ | 13.6 |
| 10+4 | 1.4 | 4 | 10 | 10 MiB | 7.0 × 10⁻¹⁸ | 17.2 |

Three copies are a little safer than 4+2, because only three disks take part and not six. They cost twice the disk for it.

For small data the table turns around. A 10 KB object as 4+2 is six appends, six disk syncs and six records with 48 bytes of header, and each read asks four nodes and
waits for the slowest. It would save 15 KB of disk. As three copies it is three appends, and a read asks one node.

## Decision

- Data is cut into stripes of 4 MiB. A stripe becomes 4 data shards and 2 parity shards of 1 MiB, on six nodes.
- A stripe of at most 128 KiB is stored as three full copies. This also applies to a small last stripe of a large object.
- Both are the same code: Reed–Solomon with k = 1 gives parity shards that are equal to the data. The scheme (k and m) is written in each stripe row, so there is no
  second path for writing, reading or repair, and the scheme can change without touching old data.

## Consequences

- Rebuilding a lost node of 1 TB of shards reads 4 TB from the others. Repair traffic is the price of the small overhead.
- A healthy read needs no arithmetic, because the data shards are the data. A read with a missing shard needs four others and one pass of the code.
- 4+2 needs six nodes. The local stack has seven, so one can be lost and there is still a place to rebuild its shards.

## When to choose differently

- **More than about twelve nodes in three or more zones:** 6+3 costs the same disk and survives three losses. It is what the production overlay with nine
  nodes could use next.
- **Archives:** 10+4 or wider. Reads are rare, so the ten-node read does not hurt.
- **Data that is read hot and rewritten often** (database files): copies, because every small change in a coded stripe forces new parity.
- **Several regions:** a copy of the coded data in each region, not one stripe across regions; otherwise each read crosses the long distance.
