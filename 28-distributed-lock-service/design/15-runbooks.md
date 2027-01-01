# 15 Runbooks

The commands are for the local stack. In Kubernetes, replace `docker compose … lock-2` with `kubectl … pod/lock-node-1`.

```bash
alias dc='docker compose -f deploy/compose/compose.yaml'
for i in 1 2 3 4 5; do curl -s -m 2 http://127.0.0.1:2180$i/v1/status; echo; done      # look here first, always
```

## No leader

**You see** `locks_has_leader` is 0, and clients get `not-leader` without a hint or `outcome-unknown`.

1. Count the nodes that answer. **Fewer than three:** start the missing ones. There is no way around it. Do not shrink the cluster by changing
   `LOCKS_PEERS`: two halves could then both believe to be a majority.
2. **Three or more answer, but none leads:** compare `term` twice, some seconds apart. If it grows, elections start and fail. Usually the nodes cannot
   reach each other's port 7000, or disks are slow (next section).
3. **Look for the line** "a connection did not prove that it is a node of this cluster". It means that the nodes have different secrets.

Clients need no care. Their library repeats, and every session gets a full lease from the next leader.

## The leader changes again and again

1. Look at `locks_disk_sync_seconds`. Writes that take longer than the election timeout of 1 to 2 seconds cost the leadership. Move the noisy neighbour
   or give the nodes their own disk.
2. Look at `locks_loop_queue` and the processor of the leader. A processor limit has the same effect as a slow disk.
3. If the network is really slow, for example between regions, raise `LOCKS_ELECTION_MIN_MS`, `LOCKS_ELECTION_MAX_MS` and `LOCKS_HEARTBEAT_MS` on all nodes together. The
   lower bound must be at least three heartbeats, or the node will not start. Failures are then noticed later.

## A lock that nobody releases

1. `curl -H "Authorization: Bearer $TOKEN" http://127.0.0.1:21801/v1/locks/NAME` shows the owner and the token.
2. **Stop the owner's process.** Its lease ends by itself, within a minute at the most.
3. There is deliberately no "break this lock" request. It would take the lock from a program that is still working, with exactly the damage that the lock is
   there to prevent. Only the fence would help then, and not every store has one.

## A node does not start: "the log is damaged"

The disk has changed data that this node may have confirmed. The other four hold it. Do not edit the files, and do not simply delete them: see the next section.

## A node has lost its disk

A node with an empty disk has forgotten its votes and confirmations. If it just started again, it could help to elect a leader that lacks a committed entry. The members
cannot be changed while running, so the repair needs a stop of the whole cluster for about a minute. There is no hurry: four nodes still survive one
more failure. Choose a quiet hour.

```bash
dc stop lock-1 lock-2 lock-3 lock-4 lock-5
for i in 1 2 3 4; do echo -n "node $i: "; dc run --rm --no-deps lock-$i inspect 2>/dev/null; done      # here node 5 is the empty one
```

Take the node with the highest `last-term`, and among equals the highest `last-index`. Copy its files, all three of them, to the empty node:

```bash
docker run --rm -v distributed-lock-service_lock-2:/from:ro -v distributed-lock-service_lock-5:/to busybox:1.37.0 sh -c 'cp -p /from/vote /from/snapshot /from/log /to/'
dc start lock-1 lock-2 lock-3 lock-4 lock-5
```

(`snapshot` is missing if the node never wrote one; that is fine.) Why this is safe: every committed entry is on three of five disks, so at least two of the
remaining four have it, and the log that is furthest ahead contains it. The test `aLostDiskIsReplacedByACopyOfTheLogThatIsAhead` plays this forty times.
Leases do not suffer as long as the stop is shorter than they are; a longer one is no danger either, since leases do not run while nobody leads.

## Two nodes lost for ever

Three remain and everything works, with no reserve. Repair one disk after the other as above, at once.

## Three nodes lost for ever

Entries may be lost that were already answered. No procedure can restore the promises.

1. Stop all clients that write to protected stores.
2. Start a new, empty cluster.
3. **Its tokens begin at 1, and the stores remember higher ones.** Every fenced write would be refused. Set the fences back to 0, and only while no old client is
   running any more. This is the reason for the first step.

## Before planned work

Take one node at a time, and wait until `followerLag` on the leader is near 0 for the node that came back. `dc stop` sends a polite signal: a leader hands
over first. `dc kill` does not.

## Practise it

`./run.sh up`, open <http://127.0.0.1:21801/>, then `dc kill -s KILL lock-N` for the leader and watch. Try it with two nodes, then with three.
