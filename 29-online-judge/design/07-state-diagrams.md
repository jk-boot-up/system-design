# States

## A submission

```mermaid
stateDiagram-v2
  [*] --> QUEUED: accepted
  QUEUED --> COMPILING: claimed
  COMPILING --> RUNNING: compiled
  COMPILING --> FINISHED: COMPILE_ERROR
  RUNNING --> FINISHED: verdict
  QUEUED --> FINISHED: INTERNAL_ERROR after 3 attempts
  FINISHED --> QUEUED: rejudge, generation + 1
```

`FINISHED` and "has a verdict" are the same thing; a check constraint in the table says so. `COMPILING` is only for people to look at: it is written after the claim, in a transaction of its own, so that a claim never waits for a submission row.

## A task

```mermaid
stateDiagram-v2
  [*] --> QUEUED
  QUEUED --> LEASED: claim, attempt + 1
  LEASED --> LEASED: heartbeat, lease + 15 s
  LEASED --> DONE: result with the current attempt
  LEASED --> QUEUED: lease ran out or given back, attempts left
  LEASED --> FAILED: third attempt lost
  QUEUED --> CANCELLED: a lower test failed
  LEASED --> CANCELLED: a lower test failed
```

A task that goes back keeps its old start tag, so it is among the next to run: its owner has waited long enough.

## The sandbox

```mermaid
stateDiagram-v2
  [*] --> Checking
  Checking --> [*]: a wall is open, exit 78
  Checking --> Empty: all walls closed
  Empty --> Loaded: agent sends a program
  Loaded --> Running: input arrives
  Running --> Loaded: ended, everything killed
  Loaded --> Empty: agent hangs up, folder wiped
  Running --> [*]: something survived the kill, exit 70
```

Both exits are deliberate. A sandbox that cannot prove that it is closed or clean must not take another program. The restart policy brings back a fresh container.
