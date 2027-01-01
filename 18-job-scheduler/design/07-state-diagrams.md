# 07 State diagrams

## Task

```mermaid
stateDiagram-v2
  [*] --> BLOCKED: has parents
  [*] --> READY: has none
  BLOCKED --> READY: last parent succeeded
  READY --> RUNNING: claimed, new token
  RUNNING --> SUCCEEDED
  RUNNING --> READY: failed or lease lost, attempts left
  RUNNING --> READY: handed back
  RUNNING --> FAILED: no attempts left, or for good
  BLOCKED --> UPSTREAM_FAILED: a task before it failed
  FAILED --> READY: run retried
  UPSTREAM_FAILED --> BLOCKED: run retried
```

`READY` has two meanings on purpose: "may start" and "may start at `available_at`". A task between two attempts is an ordinary ready task with a time in the future, so nothing has to move it when that time comes. `CANCELLED` can follow each of `BLOCKED`, `READY` and `RUNNING`.

## Run

```mermaid
stateDiagram-v2
  [*] --> ACTIVE
  [*] --> SKIPPED: missed, or overlap forbidden
  ACTIVE --> SUCCEEDED: all tasks succeeded
  ACTIVE --> FAILED: all ended, one not well
  ACTIVE --> CANCELLED
  FAILED --> ACTIVE: retry
```

## Job

```mermaid
stateDiagram-v2
  [*] --> ACTIVE
  ACTIVE --> PAUSED: pause
  PAUSED --> ACTIVE: resume, next time from now
  ACTIVE --> DONE: one-off has fired
  DONE --> ACTIVE: given a new time
```

## Shard, seen by the database

A shard is **owned** while `lease_until` lies ahead and **free** afterwards. There is no state column: time alone moves it from one to the other, and only a new owner changes the epoch. That is why a crash needs no clean-up.
