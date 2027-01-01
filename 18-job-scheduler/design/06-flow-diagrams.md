# 06 Flow diagrams

## What a firing transaction decides for each job

```mermaid
flowchart TD
  A[Job came out of the wheel] --> B{Shard still mine,<br/>same epoch?}
  B -- no --> L[Write nothing,<br/>forget the shard]
  B -- yes --> C{ACTIVE and due now?}
  C -- no --> R[Return its real next time]
  C -- yes --> D{Later than the grace time?}
  D -- no --> E{Overlap allowed, or<br/>no run active?}
  D -- yes --> M{Misfire policy}
  M -- FIRE_ONCE --> E
  M -- FIRE_ALL --> E
  M -- SKIP --> K[Record one SKIPPED run]
  E -- yes --> F[Insert run and tasks]
  E -- no --> K
  F --> N[Move the job to its next time]
  K --> N
```

## How an attempt ends

```mermaid
flowchart TD
  A[End reported, or lease ran out] --> B{Token is the current one?}
  B -- no --> C{Same end already recorded?}
  C -- yes --> D[204, nothing to do]
  C -- no --> X[409 lease-lost]
  B -- yes --> E{Outcome}
  E -- SUCCEEDED --> F[Lower the counter of each child;<br/>zero means READY]
  E -- RELEASED --> G[READY at once,<br/>attempt not counted]
  E -- FAILED or lease lost --> H{Attempts left?}
  H -- yes --> I[READY after a random backoff]
  H -- no --> J[FAILED; descendants become UPSTREAM_FAILED]
  E -- FAILED_FOR_GOOD --> J
  F --> Z{All tasks ended?}
  J --> Z
  Z -- yes --> Y[Finish the run]
```

## How a node finds its share

Every three seconds: say "alive", renew, count live nodes, compare. The target is 64 divided by the live nodes, rounded up. With too many shards, give the highest-numbered ones back. With too few, take as many expired ones as are missing. Two nodes that start together settle after two rounds: the one that came
first gives back half.
