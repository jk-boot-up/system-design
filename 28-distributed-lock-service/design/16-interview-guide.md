# 16 Interview guide

## Questions to ask at the start

| Question | Why it matters | Assumed here |
|---|---|---|
| Is the lock for saving work, or for correctness? | It decides everything. For saving work, one Redis key is enough | Correctness |
| How long are locks held? | Microseconds belong into one process, seconds to hours belong here | Seconds to hours |
| How many clients, how many changes? | One group or many | 50,000 sessions, 4,000 changes a second |
| What do the locks protect? Can it compare a number? | Without that, no lock is completely safe | A database, yes |
| How long may others wait after a crash? | The length of the lease | 10 s |
| Should clients wait in line, or give up? | Queue and notification | Both |
| One region or several? | Every change crosses the distance between a majority | One region, three zones |

Asking the first question out loud is worth more than any diagram that follows.

## A plan for 45 minutes

| Minutes | Topic |
|---|---|
| 0–5 | The questions above; name the promise: "never two holders in the table, and tokens for the rest" |
| 5–8 | The estimate |
| 8–12 | The interface: session, acquire with a request number, release with a token |
| 12–20 | One machine first: table, lease, token. Then: this machine dies |
| 20–30 | The log on five machines; how a change becomes final; how a leader is elected |
| 30–38 | **The frozen client.** Draw the time line. Show the fence in the store, on the read too |
| 38–43 | Renewals and reads without the log; limits; several groups |
| 43–45 | What you left out, and what you would measure first |

## The estimate

- 50,000 sessions, a lease of 10 s, a renewal every 3.3 s: 50,000 / 3.33 = **15,000 renewals a second**.
- 2,000 locks taken and released each second: **4,000 entries a second**, about 104 bytes each: 0.4 MB/s, times four followers: 1.7 MB/s from the leader.
- State: 50,000 sessions × about 75 bytes + 20,000 held locks × about 80 bytes = **5.4 MB**. It fits in memory a thousand times over.

The finding: storage and bandwidth do not matter. What matters is the number of disk writes, which group commit solves, and the number of renewals, which should
stay out of the log.

## The central trade-off

*How sure do we want to be, and what do we pay in delay and machines?*

| | One Redis key | A row in a database | Replicated log |
|---|---|---|---|
| Survives a machine | no, or with luck | with a failover | yes, two of five |
| Token | no | yes | yes |
| Queue | no | no | yes |
| Take and release here, 16 clients | 67,540 a second, p99 4.8 ms | 22,717 a second, p99 4.4 ms | 2,342 a second, p99 52.0 ms |
| Machines | 1 | 1 to 2 | 5 |

And the sentence that belongs with it: *none of the three protects against a frozen client. The store has to help.*

## Deep dives

**Why is a lease with a check before the write not enough?** Because time can pass between the check and the write: a garbage collection, a suspended
virtual machine, a network that delivers late. Making the gap smaller makes the accident rarer. Comparing a number in the store removes it.
`run.sh demo` freezes a real process in exactly this gap. Without the comparison the stock is 150, with it 180.

**Is it enough if the write carries the token?** No. The new holder reads, the old one writes with its older token, and the store has not yet seen the newer one. So
the new holder shows its token when it reads. This detail separates those who have read about fencing from those who have used it.

**When is an entry committed?** When a majority has it on disk *and* it belongs to the present term. Copies of an entry from an earlier term do not
count by themselves: a later leader may still replace it. That is why a new leader writes a marker entry at once. The marker settles everything before it.

**How do you stop two leaders?** You do not. A cut-off leader may believe in itself for up to two seconds. It just cannot *do* anything: changes need a majority,
and so do reads and renewals. Two leaders in the *same term* are impossible, since each node votes once per term and writes its vote to disk first.

**What does a new leader know about leases?** Only that the sessions exist. It gives all of them a full lease from now on. That can only be too long, and too long means
waiting, not damage.

**The client got no answer. What now?** It asks again with the same request number. If it holds the lock, it gets the same token. And a copy that arrives after
the release is refused, because its number is not new. Ask interviewers whether they want to see this; most systems get it wrong.

**What if 1,000 clients wait for one lock?** They wait in a queue in the table. A release and the next grant are one entry, and one client wakes up. If all of them were
told "it is free", each release would cause 1,000 requests of which 999 fail.

## Questions that may follow

| Question | Short answer |
|---|---|
| How would you add shared locks? | Several holders per lock, each with a token. The queue grants all shared requests at its head together. A writer that waits must stop later readers from passing, or it waits for ever |
| How would you change the members? | One node at a time, as an entry in the log. Old and new majority then always share a node. A new node first catches up without a vote |
| Why five and not four? | Four also survive only one failure, and have one more node that can fail |
| How do you get 100 times the load? | Several groups, names divided by hash. A token must then never be compared between groups, so a lock may move only together with its counter |
| Can a follower answer reads? | Old ones, yes. Exact ones only after asking the leader how far it is, which saves the leader little |
| Clocks? | No time of day is compared. Only two durations on two steady clocks, for the lease. If one clock ran 10 % fast, a lease of 10 s would be off by a second; a careful client stops that much earlier |
| Two regions? | A majority must be in one of them, and losing that one stops the service. Use three, and accept their distance as the delay of every change |
| How do you test it? | The same code in a simulated world with one seed. And test the test: with disks that lie, it must find errors |
| Why not lock the data in the database? | If everything is in one database, do exactly that |
| What about deadlock? | Take locks in the order of their names, or wait only for a limited time. The service does not search for cycles |

## Common mistakes

1. Talking for 30 minutes about the choice of leader, and never mentioning the frozen client.
2. "The lease is 30 seconds, so it is safe."
3. Reading the lock from a follower and acting on it.
4. Writing every renewal to the log.
5. A lock with an expiry, but no check on release whether it is still one's own.
6. Making the cluster larger to make it faster. It gets slower.
7. Comparing times of day from two machines.
8. Reporting "failed" after a timeout, when the honest answer is "unknown".
