# 0003 Copies instead of a flush for each message

## Context

`write` puts bytes into the page cache of the kernel. They survive the death of the process, but not a power cut, until the kernel writes them to disk, which can take half a minute. `fsync` forces them out and is slow, because the disk must really confirm.

When may the broker say "safe"?

## Options

| Option | Lost when | What it costs |
|---|---|---|
| After `write` on one machine | this machine loses power or its disk | nothing |
| After `fsync` on one machine | its disk dies, or the machine does not come back | one flush per group of batches |
| **After `write` on all in-sync copies** | all of them lose power within the same half minute | one round trip between machines |
| After `fsync` on all in-sync copies | all disks are lost | both |

Measured with this stack, 20,000 messages per second and then full speed, `acks=all`:

| | p50 | p95 | p99 | Full speed, messages a second |
|---|---:|---:|---:|---:|
| after `write` on all in-sync copies | 2.23 ms | 5.64 ms | 25.17 ms | 207,414 and 340,768 |
| after `fsync` on all in-sync copies | 3.47 ms | 12.85 ms | 25.17 ms | 118,847 |

The flush is cheaper than its reputation, because producers that wait together share one. The disk here is that of a virtual machine, so a server with an ordinary disk can lose more.

## Decision

Copies, without a flush for each batch. The three copies stand in three zones with separate power. A disk that dies is far more frequent than three zones without power, and against a dead disk a flush does not help at all: only a copy does.

Whoever sees it differently sets `QUEUE_FLUSH=always`. Then every append is forced before it counts, on the leader and on each follower. Producers that wait at the same time share one flush.

Three moments are forced in any case: when a segment is closed, when the controller decides, and when a broker shuts down.

## Consequences

- After a power cut of one machine its last messages may be missing although it was in the in-sync set. This is why a restarted broker leaves all sets and must catch up first (`aQuickRestartCountsAsADeath`).
- If the in-sync set has only one member left, this argument no longer holds: then only one machine protects the newest messages. `minInSync` of two stops `acks=all` before that.
- All brokers on one computer, as here, have one power supply. This stack is no evidence for the behaviour in a power cut.

## When to choose differently

With one machine or one room, or when a regulator asks for "on disk": `always`. Use disks with a protected write cache, which confirm a flush in microseconds.
