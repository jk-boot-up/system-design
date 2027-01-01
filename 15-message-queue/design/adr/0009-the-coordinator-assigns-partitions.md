# 0009 The coordinator assigns partitions, one at a time

## Context

Members of a group come, go, crash and hang. Each partition must have one reader, never two. Every rollout of a consumer service with 20 instances causes 40 changes.

## Options

| Option | What it gives | What it costs |
|---|---|---|
| Fixed partitions by configuration | nothing to build | a dead instance leaves its partitions unread until a person acts |
| Everybody stops, gets a new plan, starts again | simple to understand | 40 changes × some seconds: the whole group stands still for minutes during a rollout |
| Members compute the plan themselves | the broker stays simple | every version of the client must compute the same; one member acts for all |
| A lock per partition with a time limit | no group protocol | uneven shares; partitions wander |
| **The coordinator plans, and moves only what must move** | partitions that stay are read without a pause | the coordinator keeps two facts per partition: who should read and who still may |

## Decision

Members send one kind of request, a heartbeat: "this is what I hold". The answer: "this is what you may hold". A partition is granted only when nobody holds it. The plan is sticky: when a sixth member joins five with 30 partitions, exactly 5 partitions move (`fewPartitionsMoveWhenOneMemberJoinsOrLeaves`).

A member that cannot reach the coordinator for a session stops by itself. Its clock starts when it sends, the coordinator's when it receives, so the member is always first.

`noPartitionEverHasTwoReaders` runs 40 random histories with 1,500 steps of joins, crashes, pauses and lost answers.

## Consequences

- After the coordinator moves to another broker, the new one does not know who still reads. It grants nothing for one session. Groups therefore rest for a session after such a failover.
- Two readers are excluded as long as clocks run at the same speed. A process that is frozen *between* receiving messages and working on them can still work late. Its commit is refused, but what it does to other systems is not. Those need the offset or an event id to recognise it.

## When to choose differently

When the consumer keeps large local state, moving a partition costs minutes, not milliseconds. Then give each member a fixed identity and let its partitions wait for its return for some minutes.
