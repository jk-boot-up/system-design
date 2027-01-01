# 16 Interview guide

"Design a job scheduler" is asked often because it looks small. The interviewer waits for two moments: when you notice that a worker may be alive although you gave it up, and when you say what happens to jobs that were due while the system was down.

## Questions to ask first

| Question | Why it matters | If nobody answers, assume |
|---|---|---|
| One-off jobs, repeating jobs, or both? | repeating jobs need misfires and time zones | both |
| How exact must the time be? | seconds allow polling; milliseconds need timers | within a second, better if cheap |
| May a job run twice? Never? | decides the whole failure design | at least once, with help for targets |
| How long do tasks take? | length of leases, heartbeats | from milliseconds to hours |
| How many jobs, how many executions a day? | one database or many | 10 million, 100 million |
| Do tasks depend on each other? | graph or not | mention it, build it last |
| Whose code runs? | trusted handlers or a sandbox | trusted |

## A plan for 45 minutes

| Minutes | Do |
|---|---|
| 0–5 | questions; write down the promise: "at least once, never early, at most a second late" |
| 5–8 | the estimate |
| 8–12 | API with four calls: put a job, claim, heartbeat, end. Say why the client chooses the name |
| 12–20 | the simplest thing that works: one table, one process that polls, workers with `SKIP LOCKED` |
| 20–28 | improve the waiting: window of a minute, timing wheel. Improve the ownership: shards with leases |
| 28–38 | failures: worker dies, worker freezes, node dies, database away |
| 38–43 | scale: bursts at full hours, history, cells |
| 43–45 | what you left out |

Draw the simple version first. A candidate who starts with a timing wheel has not shown that it is needed.

## The estimate, aloud

100 million executions a day are 100,000,000 ÷ 86,400 ≈ 1157 per second. People like full hours, so say ten times that at the peak: 12,000 per second. Each execution writes at least three times: fired, claimed, ended. That makes 3,500 row changes per second on average and 35,000 at the peak. The average suits one good database server. The peak does not, unless ends are written in batches or
the full hours are spread.

A finished run is about 1.1 kB with indexes, so a day is 110 GB and a week 770 GB. History decides about storage, and jobs do not: 10 million of them at 0.6 kB are 6 GB.

Timers: with 60 seconds of window and 1157 fires per second there are 70,000 timers in memory over all nodes. That is nothing.

## The central trade

**Who may believe what, and for how long?** A lease is a bet. Too short, and you start the task again while its worker is only slow: more double work. Too long, and a dead worker's task lies there. No length is right for both, because silence has several causes. So stop looking for the right length: choose a moderate one, and make the second run harmless. That sentence, with the fencing token as its proof, is the core of the answer.

## Deep dives

**Why not simply poll every second?** Often you should. It costs one cheap query and is half a second late on average. The wheel pays off when lateness matters or when there are many nodes and shards. Say both.

**How does the timing wheel work?** Count time in ticks and write the count in base 64. A timer goes to the level of the highest digit in which it differs from now. When that digit becomes equal, the timer moves down. Insert and cancel touch a fixed number of pointers. A heap is as quick to insert into, but taking the next one out needs more steps as it grows, and it cannot cancel without a search. The price is precision: never more exact than a tick.

**How do you keep two nodes from firing the same job?** Three guards. The lease keeps them apart in normal times. The epoch, read inside the firing transaction, stops an owner that lost the shard without noticing. The unique key on job and planned time stops everything else. Then ask yourself what would happen with only the first guard: a node frozen between check and write fires twice.

**Explain fencing tokens.** Draw the time line: A claims with 41 and freezes, B claims with 42 and writes, A wakes up and writes. A's own check cannot help, because it can freeze after the check. The target compares 41 with 42 and refuses. Mention that tokens must grow, not only differ, and that the target has to take part.

**Exactly once?** Not for effects outside your database. Between "mail sent" and "noted that it was sent" there is always a gap. You choose on which side of the gap you want to be wrong. With an effect in the same database, one transaction closes the gap, and then it is exactly once.

**What about clocks?** Leases compare times. If each node uses its own clock, a fast node steals. Let one clock decide: the database's. A node measures its distance to it and counts on with a timer that never jumps.

**What happens at 02:30 on the night the clocks change?** In spring it does not exist, in autumn it exists twice. State a rule: a named time fires once, at the jump if it is missing and in the earlier pass if it is double; an interval follows elapsed time.

**The database is a single point of failure.** For firing, yes. A synchronous replica takes over in about half a minute, and the misfire policy treats the gap like any other. Running tasks do not notice until their leases end. If that is not enough for one tenant, more replicas do not help; more cells do.

## Follow-up questions

**A tenant floods the queue. What do the others feel?** With priorities alone, delay. Fairness needs a queue per tenant and a claim that goes round them: pick the tenants with the fewest running tasks, then the oldest task of each. It costs a counter per tenant. This implementation does not have it.

**How would you run ten million jobs, all at midnight?** You would not. Give each a place in a window, derived from its identifier. If they must all start at midnight, prepare the task rows before midnight with `available_at` set to midnight; then midnight is only a matter of claiming.

**How do you change the number of shards?** Make it large at the start; 64 or 1024 cost nothing. Otherwise: pause firing for one shard, move its jobs, go on.

**A task runs for six hours. Does the lease have to be six hours?** No, that is what heartbeats are for. The lease stays at 15 seconds. The time limit of the task is another number.

**How do you deploy without a gap?** A node that stops gives its shards back, and another takes them within three seconds. Workers finish or hand back.

**Could Redis do this?** A sorted set of fire times is a fine timer. Then you need the claim, the lease, the token and the next fire time to change together, in a script, and to survive a crash. It can be done. You will have built a small database.

**How would you test it?** Pure functions with fixed seeds against slow, obvious versions. Races against a real database. And real containers that are killed and frozen. The last kind finds what the others cannot.

## Common mistakes

- Marking a job as "running" without a time at which that ends. After the first crash it runs for ever.
- Setting the next fire time in another transaction than the run. A crash between them loses a run or repeats it.
- Believing that a distributed lock makes a task run once. The lock ends, the worker does not.
- Calculating the next fire time from now instead of from the planned time. Every small delay then moves the job, and one day an hour is missing.
- Storing "02:30" as a time in UTC when the user is in Berlin.
- Retrying without a random part.
- Speaking for fifteen minutes about Kafka before saying what the unit of work is.

## What to say about the weak points

One primary database takes all writes. Handlers are trusted. There is no fairness between tenants and no history of who changed a definition. Naming these before the interviewer does is worth more than one more feature.
