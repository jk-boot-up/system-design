# 04 Storage design

There is no database. The log is the database, and this page describes its files.

## The directory of a broker

```
/data
├─ lock                               held while the broker runs: two processes on one directory would destroy it
├─ high-watermarks                    topic, partition, offset; written once per second, not forced
├─ orders-0/                          one directory per partition
│  ├─ epochs                          "epoch firstOffset", one line per leader that wrote something
│  ├─ 00000000000000000000.log        a closed segment
│  ├─ 00000000000000000000.index      its sparse index; also the mark "closed properly"
│  ├─ 00000000000000000000.producers  sequence numbers of all producers, as they were when this segment began
│  ├─ 00000000000000512034.log        the active segment: the only file that is written
│  └─ 00000000000000512034.producers
└─ __offsets-1/                       positions of groups: the same format, compacted
```

A segment is named after the first offset it can hold. To find offset 700,000 the broker takes the largest name that is not above it. No list of segments is
stored anywhere, so no such list can be wrong.

## The batch

The same bytes on the network and on disk. All numbers are big-endian.

| At | Field | Bytes | Written by | Why it is there |
|---|---|---|---|---|
| 0 | base offset | 8 | leader | offset of the first message |
| 8 | length | 4 | producer | where the next batch starts |
| 12 | leader epoch | 4 | leader | which leader wrote it: lets replicas find where their logs part |
| 16 | format | 1 | producer | today 1 |
| 17 | CRC-32C | 4 | producer | over everything that follows |
| 21 | attributes | 2 | producer | compression |
| 23 | last offset delta | 4 | producer | last offset without reading the messages; stays when compaction removes messages |
| 27 | first timestamp | 8 | producer | messages store small differences to it |
| 35 | newest timestamp | 8 | producer | retention and search by time read only the header |
| 43 | producer id | 8 | producer | together with the sequence: recognises a repeated batch |
| 51 | first sequence | 4 | producer | |
| 55 | number of messages | 4 | producer | |
| 59 | messages | | producer | each: offset delta, time delta, key length, key, value length, value; numbers take one byte while they are small |

A batch header costs 59 bytes and a message about 5. With one message of 200 bytes per batch that is 32 % on top; with 300 messages per batch it is 2.6 %.
Batching is thus not only about fewer system calls.

**The order of the fields is a decision.** The leader must set the offset. If the checksum covered it, the leader would have to compute the checksum again for every
batch, and from then on the checksum would prove only what the leader had, not what the producer sent.

## The sparse index

One entry per 4 KB of log: offset relative to the segment (4 bytes), position in the file (4), newest timestamp before that position (8).

- A segment of 64 MB has about 16,000 entries, or 256 KB. The index is 256 times smaller than the data and is mapped into memory.
- A lookup is a binary search over the entries (14 steps) and one read of 8 KB that scans batch headers.
- The timestamp column answers "where was the log at 14:05?" with the same structure. It holds the *newest time before* the entry, which never decreases, although
  the clocks of producers do go back.

A complete index (one entry per message) would be a fifth as large as the data for small messages and would have to be kept correct while writing. The sparse one can be built
again from the log at any time, and it is: when an index file is missing or its own checksum is wrong, the segment is scanned.

**The index of the active segment is only in memory.** A restart must scan the active segment anyway to find a torn tail, and builds the index on the way. So the file is written
once, when the segment is closed, and its presence means "this segment is complete and on disk".

## Closing a segment

The order matters, because the computer can stop between any two lines:

1. force the log file to disk;
2. write the index to a temporary file, force it, rename it;
3. save the producers' sequence numbers for the next segment, in the same way;
4. create the next segment.

| The computer stops | What the restart finds | What it does |
|---|---|---|
| before 2 | a log file without an index | scans it: it is the active segment |
| between 2 and 4 | a complete segment and no next one | creates the next one |
| after 4 | an empty active segment | nothing to do |

## Recovery

`PartitionLog.open` reads the index footer of every closed segment (next offset, newest time, file size, checksum) and scans only the active segment: length, checksum and
offset of each batch. At the first batch that is not whole and correct it cuts the file. What follows such a batch is not looked at, even when it seems fine: a hole in the middle of a log
is worse than a shorter log, because the other replicas can fill the end but would never notice the hole.

`PartitionLogTest.aTornTailIsCutAtEveryPossiblePlace` cuts the file at every single byte of the last batch and opens it again.

## Keeping and deleting

| Policy | What goes | Rule |
|---|---|---|
| by age | whole closed segments whose newest message is too old | never above the high watermark |
| by size | the oldest closed segments, until the partition fits | the same |
| compaction | in closed segments, every message for whose key a newer one exists | uses only committed messages, both to remove and as the reason to remove |

Deleting works on whole files, so it is one `unlink` instead of a million deletes. The price is precision: a message can live as long as its segment is open, plus the retention time. A quiet partition
closes its segment after an hour for this reason.

A consumer may be reading a segment at the moment it is deleted. The file is counted: the name disappears at once, and the last reader closes the file.

## Why not a real database underneath

A table with an index on the offset must update a tree for every insert, writes everything twice (journal and table) and needs a vacuum or a compaction to give space back. All of this buys updates
and lookups by other columns, which a log never needs. The [decision record](adr/0001-a-log-not-a-queue.md) has the comparison.
