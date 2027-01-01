# 04 Storage design

There is no database in this system. This document describes the files that take its place. The code is in `wal`, `chunk`, `index` and `storage`.

## The folder of a server

```
/data
├── wal
│   ├── 00000012.checkpoint      what is still needed from files up to 12
│   ├── 00000013.wal             records since then
│   └── 00000014.wal             open for writing
└── blocks
    ├── raw-1767225600000-1767232800000      two hours of raw samples
    │   ├── meta     plain text: times, counts, parents
    │   ├── index    symbols, series, posting lists
    │   └── chunks   compressed samples
    ├── 300s-1767225600000-1767232800000     the same hours, one window for 5 minutes
    └── 3600s-…
```

## The log

| Field | Bytes | Meaning |
|---|---|---|
| length | 4 | of the payload |
| checksum | 4 | CRC-32C of the payload |
| payload | length | type 1: new series (number and labels); type 2: samples (series number, time as difference, 8 bytes of value) |

Samples name their series by number, so a record of samples only makes sense when the record with the series was read before. That is the reason why replay stops at the first damaged record instead of jumping over it. Files behind it are set aside with the ending `.damaged`.

**Checkpoint.** After a block was cut, the head is written into a checkpoint, and older log files are deleted. While the checkpoint is being written, scrapes go on into a new log file. Some samples are then in both. Replay meets them twice and skips the second, because its time is not newer. No lock is needed for this.

## A chunk

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/database-design--a-chunk.dark.svg">
  <img alt="A chunk diagram" src="diagrams/database-design--a-chunk.light.svg">
</picture>

| Change of the distance | Bits |
|---|---|
| none | `0` |
| −64 to 63 ms | `10` + 7 |
| ± 8 s | `110` + 14 |
| ± 2 h | `1110` + 24 |
| anything | `1111` + 64 |

| Value | Bits |
|---|---|
| the same | `0` |
| the changed bits fit in the window of the sample before | `10` + window |
| new window | `11` + 5 (zeros in front) + 6 (length) + window |

Example, from the animation: 1000, 1010, 1020 at a distance of 15 s take 128, then 45, then 7 bits.

## The index of a block

| Part | Content |
|---|---|
| symbols | every label name and value once; the other parts name them by number |
| series | in label order: the symbol numbers of the labels, then for each chunk its kind, times, number of samples, place and length |
| posting lists | for each pair of label and value the sorted series numbers, each stored as the distance to the one before |
| directory | for each label and value, where its list begins |
| offsets, checksum | where the parts begin; CRC-32C over everything |

Index and chunks are mapped into memory. The operating system keeps what is used and drops the rest. On the heap are only the label texts and the directory.

## The chunks of a coarse block

One series has seven chunks where a raw one has one: COUNT, SUM, MIN, MAX, FIRST, LAST, INCREASE. FIRST carries the time of the first sample of its window, all others the time of the last one.

## What a block costs beside its samples

Labels and posting lists are stored once per block, so a short block is expensive. Measured in the local stack: a raw block with 13 samples a series takes 7 bytes a sample, and the first block after a start, with 2 samples a series, takes 27. A block of two hours from `PostgresYardstickIT` holds 480 a series and takes 2.25. This is the reason for two hours, and for merging.

## Who may write what

| Data | Writer | Protection |
|---|---|---|
| log, head | everyone who appends | one append lock |
| blocks | maintenance, one at a time | written beside, forced, renamed |
| list of visible blocks | maintenance | read-write lock; readers hold it while they collect samples |

## Retention

| Resolution | Kept | Deleted by |
|---|---|---|
| raw | 15 days, or less when `retentionBytes` is reached | whole blocks |
| 5 minutes | 90 days | whole blocks |
| 1 hour | 2 years | whole blocks |

Age is counted from the newest sample in the store and not from the clock. A machine that starts with a wrong date must not delete a year of history. For the same reason a sample more than ten minutes in the future is refused. A merged block may span at most a third of its retention, or it would keep old samples far too long.

## The state of the router

One JSON file with alerts, groups and silences. It is replaced as a whole: written beside, forced, renamed. A few hundred alerts are a few hundred kilobytes, and only changes are written.
