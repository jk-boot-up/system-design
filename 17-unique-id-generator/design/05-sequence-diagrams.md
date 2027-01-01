# Sequence diagrams

## A call for 100 identifiers
```mermaid
sequenceDiagram
  participant C as Caller
  participant H as HTTP layer
  participant G as SnowflakeGenerator
  participant W as WorkerWindow
  C->>H: POST /v1/ids/snowflake?count=100
  H->>G: next(100)
  G->>W: take(100, clock, 50 ms)
  W->>W: read last tick, then the clock
  W->>W: first = max(last tick + 1, now)
  W->>W: end inside drift budget? before until?
  W->>W: compare-and-set last tick
  W-->>G: first tick
  G-->>H: ticks + worker number
  H-->>C: 200, 100 texts
  Note over C,W: no lock, no database
```

If another thread was faster, the compare-and-set fails and `take` starts again with the new last tick.

## A node starts, works and ends
```mermaid
sequenceDiagram
  participant N as Node
  participant D as PostgreSQL
  N->>D: acquire: oldest free number
  D-->>N: worker 1, epoch 1, from 0, until 10:01:00
  N->>N: open the web server
  loop every 10 s
    N->>D: renew worker 1 if epoch = 1
    D-->>N: until = now + 60 s
  end
  Note over N: SIGTERM
  N->>N: finish the running requests
  N->>N: seal the window, last used 10:07:12.345
  N->>D: release: until = 10:07:12.346, epoch 2
```

Sealing comes before releasing. The other order would leave a moment in which the number is free and still in use.

## A frozen node meets its successor
```mermaid
sequenceDiagram
  participant A as Old node
  participant D as PostgreSQL
  participant B as New node
  A->>D: renew worker 0
  D-->>A: until 10:01:00
  Note over A: frozen from 10:00:30
  Note over D: 10:01:00 passes
  B->>D: acquire
  D-->>B: worker 0, epoch 2, from 10:01:00
  B->>B: identifiers from 10:01:00 on
  Note over A: awake at 10:01:20, its clock still says 10:00:30
  A->>A: identifier with time 10:00:30: allowed, unique
  A->>D: renew worker 0 if epoch = 1
  D-->>A: 0 rows
  A->>D: acquire another number
```

## A range runs low
```mermaid
sequenceDiagram
  participant C as Caller
  participant S as SegmentAllocator
  participant D as PostgreSQL
  C->>S: next()
  S-->>C: 800
  Note over S: a fifth is left
  S-)D: next_value + 1000 (background)
  C->>S: next()
  S-->>C: 801
  D--)S: 2001 to 3000
  Note over S: spare range is ready
  C->>S: next() after 1000
  S-->>C: 2001, without waiting
```

The jump from 1000 to 2001 is real: another node had taken 1001 to 2000 in the meantime.
