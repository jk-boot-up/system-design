# 15 Runbooks

`q` stands for `docker compose -f deploy/compose/compose.yaml exec -T tools queue`. In Kubernetes run the same tool in a pod that has the client secret.

## Copies are missing

`queue_under_replicated_partitions > 0`

1. `q topics` shows which broker is absent from the in-sync sets.
2. Marked GONE: the process or the machine is dead. Restart it. It copies what it missed and joins by itself; nothing else is needed.
3. Alive but not in the sets: it is too slow. Look at its disk and network. A broker that comes and goes in the sets every few seconds is worse than one that is away, because every change is a write on the controller. Stop it.
4. Until it is back: with three copies and a minimum of two, one more failure stops writing. Do not restart anything else.

## A partition has no leader

`q topics` shows `leader NONE`.

1. The in-sync set next to it names the brokers that have every committed message. Bring back **one of these**. Another one does not help, and the controller will not choose it.
2. If that disk is lost for good, a decision is needed that no program should make alone: give up the messages that only it had, or wait. This version has no command for it, on purpose. The way out is to create a new topic and send
   from the source again.

## The controller is away

Messages flow. What does not work: elections, new topics, changes of in-sync sets.

1. Restart it. It reads its journal and gives all brokers one session of grace.
2. If its disk is lost: **do not start it empty.** Brokers refuse a view that is older than their own and write `did it lose its disk?`. Restore the journal from the volume snapshot. This is why the controller's volume needs snapshots although it is only a few megabytes.

## A group falls behind

`q group NAME` shows the lag per partition.

| Picture | Cause | Action |
|---|---|---|
| all partitions behind, evenly | the consumers are too slow together | more members, at most one per partition; then faster handling: write to the database in batches |
| one partition far behind | one key dominates, or one member is stuck | look for the key; spread it if its order does not matter |
| lag grows, members come and go | the work between two polls takes longer than the allowed gap | fewer messages per poll, or a longer gap |
| lag stands still, one offset repeats | a message that cannot be handled | below |

More partitions help only new messages, and they change the partition of each key.

## A message that nobody can handle

The consumer fails, restarts, reads the same message and fails again. The log does not skip by itself: that would be a silent loss.

1. In the consumer: catch the error, write the message to a topic `NAME.failed` together with its partition, offset and the reason, then commit and go on.
2. When the batch itself cannot be read, move the position by hand: stop the group, `assign` the partition with a small program, `seek` behind the offset, `commit`. A commit without membership is accepted only while the group is empty.

## A disk is full

The broker stops itself with exit code 74 on the first failed write. The others take over.

1. Shorten the retention of the largest topics; it is applied to closed segments. In this version settings are fixed when a topic is created, so plan for it: `queue_log_bytes` and the alert are the real tool.
2. Give the volume more space, then start the broker. It cuts the half-written batch and follows.

If the disks of all brokers fill up at the same pace, they fail one after the other within minutes. Do not restart the first one without fixing the cause.

## Restarting all brokers

One at a time. After each: wait until `queue_under_replicated_partitions` is 0 on **all** brokers. Then the next.

```bash
for b in 1 2 3; do
  docker compose -f deploy/compose/compose.yaml restart broker-$b
  until q topics | grep -v '^broker' | grep -vcE 'in sync \[[0-9], [0-9], [0-9]\]' | grep -qx 0; do sleep 1; done
done
```

## Things this version cannot do, and what to do instead

| Wish | Way around |
|---|---|
| more partitions | create `orders-v2`, let producers switch, let consumers finish `orders` first, then switch |
| a new broker takes over part of the load | only new topics are placed on it |
| delete a topic | stop its clients and let the retention empty it |
