# Runbooks

The commands use this shorthand on the local stack:

```
s3() { curl -s --aws-sigv4 "aws:amz:us-east-1:s3" --user admin:admin-secret-only-for-local-use "$@"; }
s3 http://localhost:21401/_admin/nodes
```

## A storage node does not answer

1. `GET /_admin/nodes`: is it one, or several? If it is three or more, look at the network first. The system starts no rebuild in that case, on purpose.
2. One node, and it will be back within 15 minutes: do nothing. Reads and writes go on.
3. It will not come back: do nothing either. After 15 minutes the rebuild starts. Watch `GET /_admin/repairs`: `waiting` must fall, and `mostUrgentMargin` must not be 0.
4. A new empty node may take over the old id and address. The audit then finds the missing shards, and they are written back to it.

## `mostUrgentMargin` is 0 or lower

At least one stripe can lose nothing more. Do not restart, update or drain any storage node. Find the nodes that are down and bring back the one that is fastest to repair: a returned disk helps at once, a rebuild needs time. If the repair fails with
"only 3 of the 4 shards needed", the data is on the silent nodes and nowhere else. Do not delete their disks.

## Repairs do not finish

- "no free node without a shard of this stripe": fewer than six usable nodes besides the lost one, or all are above 95%. Add a node.
- "the rebuilt shard differs from the one that was stored": one of the sources is damaged in a way that its own node does not see. Run `POST /_admin/run/scrub`, then look at `/corrupt` on the nodes.
- Tasks fail again and again on one node: see `objects_node_errors_total`.

## A node has stopped taking writes

`node_writes_disabled` is 1 after a failed write or sync. The node still reads. Look at the kernel log of the machine. If the disk is bad, drain the node. If it was full or a passing fault, restart it: the start checks the end of the last file. Do not only
restart it without a look; a sync that failed can hide lost data.

## Take a node away on purpose

1. `POST /_admin/nodes/5/drain`. It gets nothing new, and its shards are copied to others.
2. Wait until `waiting` is 0, run `POST /_admin/audit`, and check that `/stats` on the node shows 0 shards.
3. Stop it. With seven nodes in all, drain only one at a time: a coded stripe needs six.

## Disks are filling up

1. `node_dead_bytes` is large: `POST /_admin/run/compact`.
2. It is small, and `objects_gc_waiting` is large: a node that is down keeps deletes waiting.
3. Neither: the data is real. Look for buckets with many old versions, and add nodes. New data goes to them; old data stays where it is.

## An object was deleted by mistake

In a bucket with versions: `GET /{bucket}/{key}?versions`, then delete the marker with `?versionId=`. In a bucket without versions the name is gone. Within the grace of 5 minutes the bytes are still there; stop the maintenance pods at once and restore
the rows from the point-in-time backup of PostgreSQL. After that the bytes are gone.

## PostgreSQL has to be restored from a backup

The restored metadata is older than the disks. Objects written since then have bytes but no names, and the audit would see them as garbage and **delete them**. So start with `OBJECTS_MAINTENANCE=false` everywhere, compare, and only then turn it on again. Objects
deleted since then have names but no bytes; reads of them fail with 503, and their repair tasks fail visibly.
