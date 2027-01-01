# 10 Events

## Internal topic `__offsets`

| | |
|---|---|
| Key | group, zero byte, topic, zero byte, partition |
| Value | the next offset to read, 8 bytes |
| Partitions | 4 locally, 16 in the cluster files; the partition of a group is a hash of its name |
| Kept | compacted: the newest position of each group and partition |
| Written by | the leader of the partition, on behalf of the group's members |
| Read by | the same broker when it becomes leader |

Clients can neither read nor write topics whose name starts with two underscores.

## Journal of the controller

One compacted log on the controller's disk. Each record is forced to disk before anybody learns about it.

| Key | Value | Written when |
|---|---|---|
| `node/2` | address, zone, incarnation, alive | a broker appears, disappears or restarts |
| `topic/orders` | settings and first placement | a topic is created |
| `partition/orders/3` | leader, epoch, version, replicas, in-sync set | an election, or a change of the in-sync set |

The offset of the newest record is the version of the view. Compaction leaves holes but never lowers it, so "newer" stays comparable after a restart.

## What a producer should put into a message

The broker does not look inside. Advice for the teams that use it:

- a **key** that names the thing whose events must stay in order (an order, an account), and nothing broader: one key can never be faster than one partition;
- an **event id**, so that a consumer can recognise an event it has already handled;
- a **version** of the format, because messages are read long after the code that wrote them has gone.
