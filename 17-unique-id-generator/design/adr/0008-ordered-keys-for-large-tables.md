# 0008 Ordered keys for large tables

## Context
The identifier becomes the primary key of large tables. PostgreSQL keeps every index as a B-tree, so the value of a new key decides which page is changed. We measured it instead of repeating what is usually
said: two million rows for each kind of key, a cache of 32 MB, the same rows in the same order of arrival.

## Options
| Kind of key | Index | Leaf pages filled | Write-ahead log | Index pages read back | Index and table pages for the 1000 newest rows |
|---|---|---|---|---|---|
| Number series, one node | 42.9 MB | 90.0 % | 250 MB | 1 | 7 + 11 |
| Number series, eight nodes | 72.5 MB | 53.3 % | 274 MB | 1 | 28 + 11 |
| **Snowflake, eight nodes** | 59.5 MB | 64.9 % | 262 MB | 1 | 11 + 11 |
| Random 64-bit number | 57.9 MB | 66.7 % | 340 MB | 206,810 | 2794 + 11 |
| **UUID version 7, eight nodes** | 84.2 MB | 64.4 % | 302 MB | 1 | 14 + 13 |
| UUID version 4 | 76.6 MB | 70.7 % | 409 MB | 448,991 | 2818 + 13 |

The method and all columns are in [results.md](../../tests/performance/results.md).

## Decision
Snowflake identifiers as primary keys, and UUID version 7 where 128 bits are needed. Random keys, version 4 or encrypted numbers, do not become primary keys of tables that outgrow the memory. Where strangers must see something
random, the public code is calculated from the key and not stored.

## Consequences
- **Hardly any reading during inserts.** With random keys the index outgrew the cache, and PostgreSQL had to fetch a page again for every tenth row (64 bits) or every fourth to fifth (version 4). With ordered keys
  it fetched one page in two million rows.
- **Less log.** UUID version 4 wrote 409 MB where version 7 wrote 302 MB: after a checkpoint, the first change of each page logs the whole page, and random keys change them all.
- **The newest rows lie together.** To find the 1000 newest keys, PostgreSQL touched 11 index pages instead of 2794.
- **The index is *not* smaller.** That surprised us. Identifiers from eight nodes arrive almost in order, but not exactly, so full pages are split in the middle and the left half never fills up again: 65 % full, the same as
  with random keys. Only a single counter reaches 90 %. `REINDEX CONCURRENTLY` on an old partition gets the space back. Number series from eight ranges are the worst case, with 53 %.
- 64 bits against 128: 59.5 MB against 84.2 MB for the same rows, and again in every foreign key and every other index.
- "Newest first" and "since ten o'clock" read along the primary key, and no index on a time column is needed.
- All inserts meet at the right edge of the index. In one PostgreSQL that is good for the cache; in a store that splits tables by key range it is a hot spot.

## When to choose differently
- **The table stays small**, so its index fits into memory: then the difference is hardly noticeable, and version 4 is fine.
- **The store spreads rows by a hash** (Cassandra, DynamoDB): order of the partition key has no effect.
- **The store splits by range** (Spanner, CockroachDB, HBase): choose a key that is *not* ordered, or put a hash in front.
- **The time of creation is a secret**: version 4, and pay.
