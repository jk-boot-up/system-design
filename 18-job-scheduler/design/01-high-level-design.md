# 01 High-level design

## Three questions

A scheduler answers three questions, and each has its own mechanism here.

1. **When is it time?** A timing wheel in memory waits for the fire times of the next minute.
2. **Who may fire?** Leases on 64 shards make one node responsible for each job.
3. **Who does the work, and what if they vanish?** Leases with fencing tokens on tasks.

The first is about speed, the other two about being right when machines fail. The database holds the truth for all three. Everything in memory is a copy that can be thrown away.

```mermaid
flowchart TB
  subgraph node [One scheduler node]
    API[HTTP API<br/>virtual threads]
    SM[Shard manager<br/>every 3 s]
    TL[Trigger loop<br/>owns the wheel, every 10 ms]
    FT[Fire threads<br/>batches of 500]
    RS[Ready signal<br/>one probe per 200 ms]
    RP[Reaper<br/>every 1 s]
    LI[Listener<br/>LISTEN]
    CK[Database clock]
  end
  SM -->|shards and epochs| TL
  CK -->|time| TL
  TL -->|due jobs| FT
  LI -->|job changed| TL
  LI -->|task ready| RS
  API -->|waiting claims| RS
  API --> DB[(PostgreSQL)]
  SM --> DB
  FT --> DB
  RP --> DB
  RS --> DB
```

## The life of one firing

**Loading.** Every 10 seconds the trigger loop reads the fire times of its shards that have come into the 60-second window. The query uses the partial index `job_due (shard, next_fire_at)`. Each time becomes a timer in the wheel.

**Waiting.** The wheel turns every 10 milliseconds. A timer 45 seconds away lies on the coarsest level it needs, where one slot is 41 seconds wide, and moves down twice on its way. A job that is created with a fire time inside the window is announced by a notification and
gets its timer at once.

**Firing.** All jobs that became due in this turn go to a fire thread in batches of up to 500. One transaction checks the shard leases, locks the job rows, asks the misfire planner what to do, inserts runs and tasks, and moves each job to its next time. The new times come back to the loop, and those inside the window become timers again.

**Claiming.** Workers have been waiting inside the claim call. The commit sends a notification, the waiting claims wake up, and each takes as many tasks as its worker has free slots.

**Ending.** The worker reports the end with its token. If other tasks wait for this one, their counters go down. If it was the last, the run is finished.

## What each part may assume

| Part | May assume | Must not assume |
|---|---|---|
| Trigger loop | it is the only thread that touches the wheel | that a timer is still right when it goes off: the job may have been paused |
| Firing transaction | nothing; it checks lease, state and time itself | that the node still owns the shard |
| Shard manager | leases end no earlier than it calculates | that other nodes see the same number of live nodes |
| Worker | nobody else has its token | that nobody else works on the task |
| Target | a larger token is newer | that a request comes only once |

The right-hand column is the design. Each part was written as if its neighbour could be wrong at any time.

## When something fails

| Failure | What happens | Delay |
|---|---|---|
| A worker dies | its lease runs out, the reaper ends the attempt, another worker claims | up to 15 s + 1 s + backoff |
| A worker freezes and wakes up | its token is old: the scheduler and the target refuse it | none for others |
| A scheduler node dies | its leases run out, others take its shards and load them; the misfire policy judges what is late | up to 10 s + 3 s |
| A scheduler node stops as planned | it gives the shards back | up to 3 s |
| A notification is lost | a waiting claim is served by the probe; a new job by the regular load | 0.2 s; up to 12 s |
| The database is away | nothing fires; claims get 503 and are repeated; running tasks go on until their lease ends | the length of the outage |
| A worker cannot reach any scheduler | it stops its tasks one second before their leases end | |

## Why the parts are not separate services

Triggering, queueing and the API could be three services. They share one database and one kind of failure, and the busiest of them uses a fraction of a processor core. Splitting them would add network calls between steps that now share a transaction. The worker is separate, because it belongs to
other people and scales with the work and not with the number of jobs.

Decisions with their alternatives: [decision records](adr/README.md).
