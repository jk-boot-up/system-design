# 01 High-level design

## The idea in four steps

1. **One table.** Sessions, locks and queues are one small table in memory. Changing it is easy as long as one machine does it.
2. **One log.** That machine may die. So every change is first written, as a command, to a log that five machines agree on. Same commands, same order,
   same table everywhere.
3. **Leases.** A holder may die too. So a lock belongs to a session, and a session ends when it is not renewed.
4. **Tokens.** A holder may only *seem* dead and come back. So every grant has a larger number than the one before, and the store refuses old numbers.

Each step repairs what the step before cannot do. The fourth is outside the lock service, which is why it is so often forgotten.

## The parts

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="diagrams/high-level-design--the-parts.dark.svg">
  <img alt="The parts diagram" src="diagrams/high-level-design--the-parts.light.svg">
</picture>

| Part | Task | Why it is a part of its own |
|---|---|---|
| `LockTable` | The rules for locks. Input: commands. Output: results and events | It must give the same result on five nodes, so it has no clock, no random numbers and no settings |
| `RaftNode` | Agree on the order of commands | Knows nothing about locks. Can be tested as Raft and nothing else |
| `LockServer` | Joins the two. Keeps the clocks of the leases and the callers that wait | Only a leader needs these, and they must vanish when it stops leading |
| `LockNode` | The thread, the queue, start and stop | The only place where time is real |
| `FileRaftStorage` | Remember promises | Its way of failing (half a record) needs its own tests |
| `EventHub` | Serve watchers | They are slow, and must not hold up the thread that decides |

## What happens to one "acquire"

The leader puts the command in its log, sends it to four followers, and writes it to its own disk at the same time. When two followers have
answered "on my disk", three of five have it: it is *committed*. The leader applies it to its table, and the table says "granted, token 7". The two
slower followers get it as well, but nobody waits for them.

If the lock is busy, the same way leads to a place in the queue. The HTTP answer is held back until a later command, a release or the end of a lease,
grants the lock. So there is no polling, and when a lock becomes free exactly one client wakes up. With 1,000 waiters that saves 999 useless requests
per release.

## Three kinds of requests

| Kind | Examples | Way | Disk |
|---|---|---|---|
| Changes | open, acquire, release, end of a lease | Through the log | One shared write on each node |
| Confirmed reads | look at a lock, renew | The leader asks a majority "am I still the leader?" | None |
| Local reads | watch, look with `consistency=local` | Any node, from memory | None |

Putting renewals in the second row is the most important decision for capacity: they are the most frequent request by far
([decision 0004](adr/0004-renewals-stay-out-of-the-log.md)).

## When something fails

| What fails | What clients notice | Why nothing breaks |
|---|---|---|
| One or two followers | Nothing | Three of five are still there |
| The leader | 1.0 to 2.8 s without answers; the library repeats | The next leader has every committed entry, and repeating is safe |
| Three nodes | No answers until one is back | Two nodes cannot know whether the other three go on without them |
| A cut between two and three nodes | Clients on the small side are sent away | The small side cannot commit and its leader steps down |
| A client crashes | Others wait for the rest of its lease | The leader ends the session through the log |
| A client is frozen | It loses its lock and does not know it yet | The store refuses its old token |
| A disk damages old data | That node does not start | Its promises are kept by the others |

## What limits it

All changes pass through one thread of one leader and wait for disks. That is a ceiling, and it is not raised by more nodes. It is far away: one
group manages about 7,500 changes a second on a laptop that also runs everything else. Beyond that, lock names are divided over several independent groups;
[14](14-capacity-and-performance.md) shows when.
