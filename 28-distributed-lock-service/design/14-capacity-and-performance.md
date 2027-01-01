# 14 Capacity and performance

## The task in numbers

| Assumption | Value |
|---|---|
| Programs with a session | 50,000 |
| Lease and renewal | 10 s, renewed after a third |
| Locks taken at the busiest time | 2,000 a second |
| Locks held at the same time | 20,000 |
| Name of a lock | 18 characters |

## From there to requests, bytes and machines

**Requests.** Renewals: 50,000 / 3.33 s = 15,000 a second. Changes: 2,000 acquires + 2,000 releases = 4,000 a second. Sessions come and go too: if each lives
for an hour, 2 × 50,000 / 3,600 = 28 a second, which can be ignored.

**Log.** A release is a few bytes shorter than an acquire (04 Data design), so count 104 bytes for both: 4,000 × 104 = 416 KB a second.
The snapshot removes it again and again; with a snapshot after every 100,000 entries the log file stays under 110,000 × 104 = 11.4 MB.

**State.** Sessions: 38 + 12 + 12 + 4 + 8 = 74 bytes, × 50,000 = 3.7 MB. Locks: 20 + 38 + 8 + 8 + 4 = 78 bytes, × 20,000 = 1.6 MB. A snapshot is thus **5.3 MB**. As
Java objects it is perhaps ten times as much, still far below 1 GB.

**Snapshots.** With the default of 10,000 entries, 4,000 changes a second would mean 5.3 MB every 2.5 s. Set `LOCKS_SNAPSHOT_EVERY` to 100,000 at this size:
5.3 MB every 25 s.

**Network from the leader.** Entries to four followers: 4 × 416 KB = 1.7 MB a second. Heartbeats that prove leadership are about 50 bytes each and
shared. Even 500 rounds a second are 500 × 4 × 50 = 100 KB. Answers to 19,000 requests of about 300 bytes: 5.7 MB a second. Together under 8 MB a second, or 60 Mbit/s.

**Machines.** Neither memory nor disk space nor network asks for more than one machine. Five are there for safety.

## Measured here

The full table with the command and the machine is in [results.md](../tests/performance/results.md).

| Phase | Clients | Operations per second | p50 ms | p95 ms | p99 ms | max ms | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| warm-up, not counted | 32 | 2235 | 24.9 | 47.7 | 109.7 | 212.7 | 0 |
| own lock: acquire and release | 1 | 613 | 2.9 | 4.8 | 10.2 | 98.1 | 0 |
| own lock: acquire and release | 16 | 3393 | 8.8 | 14.6 | 26.0 | 53.8 | 0 |
| own lock: acquire and release | 64 | 5947 | 17.6 | 41.0 | 96.6 | 158.6 | 0 |
| own lock: acquire and release | 128 | 7517 | 29.7 | 59.6 | 124.2 | 196.2 | 0 |
| one lock for all: wait, acquire, release | 32 | 1081 | 54.6 | 91.0 | 142.9 | 189.5 | 0 |
| check: holders at the same time or tokens out of order | | 0 | | | | | |
| read, linearizable | 64 | 13953 | 4.0 | 8.5 | 14.3 | 151.1 | 0 |
| warm-up of the followers, not counted | 64 | 9919 | 5.2 | 14.4 | 26.1 | 65.2 | 0 |
| read, any node, may be old | 64 | 14120 | 4.0 | 8.4 | 15.2 | 53.3 | 0 |

- **Changes: up to 7,517 a second**, with 128 clients. The task asks for 4,000. The goal of 1,000 is met with 16 clients.
- **The slowest one percent with 16 clients is 26.0 ms in this run**, and the goal is 50 ms. In the run before, on nodes that had just started, it was 57.8 ms. So the goal is met by warm nodes only.
- One client alone gets 613 a second and waits 2.9 ms for a pair of changes. Twelve times as many changes come from 128 clients, because commands that arrive together share a disk write.
- **One lock that everybody wants** gives about 1,000 changes a second, and two holders never met. That is the sum of the steps one after the other: give, tell the next one, take back.
- Confirmed reads are more than twice as fast as changes. Old answers from any node are not faster than confirmed ones here, since all nodes share the same processors.
- After the death of the leader the client got no answer for 2.8 s in this run and 1.6 s in another. Four demos showed a new leader after 1.0 to 1.6 s. The session was still alive each time.

The same work on other kinds of lock, 16 clients (`./run.sh compare`):

| Lock | Changes a second | p50 | p99 |
|---|---|---|---|
| One Redis, a key that expires | 67,540 | 0.2 ms | 4.8 ms |
| One PostgreSQL, a row | 22,717 | 1.2 ms | 4.4 ms |
| This service, five nodes | 2,342 | 11.8 ms | 52.0 ms |

Five nodes that agree are ten times slower than one database and thirty times slower than one Redis. That is what surviving the loss of two machines costs here, on one shared disk.

**Memory decides whether the leader stays leader.** With a heap of 60 percent of its 192 MB the leading node reached the limit under load, stood still while the system looked for memory, and lost its place: 6,412 reads failed in that run. The heap is now a third, and the leader stayed at 159 MB through two full runs without an error.

## The bottleneck

For one client it is waiting: a change needs a disk write on the leader and on the second-fastest follower, plus the way there and back. On this computer all five nodes write
to *one* disk at the same moment, which is worse than five machines with a disk each.

For many clients it is the processor. Group commit takes the disk out of the way, and then HTTP, JSON and the switching between five nodes, a load generator and the
neighbours on four processor cores of the Docker machine set the limit. On real machines the limit moves to the one thread that owns the leader's table.

## At 10 times the load

500,000 sessions, 40,000 changes, 150,000 renewals a second.

1. **Renewals first.** One session per machine instead of per program divides them by ten or more. A longer lease for everybody who can live with it divides them again.
2. **Old answers from followers.** Status pages, dashboards and watchers ask followers, so the leader only decides.
3. **Two to five groups.** Names are divided by hash; each group is a cluster like this one. Nodes of different groups may share machines, so long as their leaders are
   spread.
4. The snapshot moves to a thread of its own: 53 MB in one piece would hold up the heartbeats.

## At 100 times the load

400,000 changes a second. With 10,000 for each group that is 40 groups, and with reserve 60. New problems appear that have nothing to do with Raft:

- **Finding the group.** A fixed table of 1,024 slots, each assigned to a group, kept by clients and changed rarely.
- **Moving a slot.** Stop new grants, let the leases end, and give the new group a start value for tokens that is larger than any in the old one. If this is
  forgotten, the stores refuse the new holders.
- **One very popular lock** stays in one group, and no division helps. Its limit is the work itself: if each holder keeps it for 10 ms, no more than 100 a second can
  have it. Then the lock is the wrong tool. Divide the data, or send the work through a queue.

## Failure, in time

| Event | Time until locks are given again | Made of |
|---|---|---|
| Planned stop of the leader | under 0.3 s in the simulator | one message, one election without waiting |
| Crash of the leader | 1.0 to 2.8 s measured; at most about 4 s if the first election fails | 1 to 2 s of silence, a question, a vote, the marker |
| Crash of a holder | what is left of its lease, up to 10 s | the lease |
| Crash of both | election + a full lease, up to 12 s | the next leader starts all leases again |
