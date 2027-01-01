# Sequences

## A program with ten tests on two runners

```mermaid
sequenceDiagram
  actor P as Person
  participant J as judge-service
  participant D as PostgreSQL
  participant A as Agent 1 and sandbox
  participant B as Agent 2 and sandbox
  P->>J: POST /submissions (key)
  J->>D: submission + COMPILE task, one transaction
  J-->>P: 202, address of the submission
  D--)J: signal: work
  A->>J: claim (was waiting)
  J-->>A: COMPILE, attempt 1
  A->>J: class files
  J->>D: artifact + tasks for tests 1-5 and 6-10
  A->>J: claim
  B->>J: claim
  P->>J: GET /submissions/1?wait=20
  B->>J: tests 6-10 passed
  Note over J: tests 1-5 are still open: no verdict yet
  A->>J: tests 1-5 passed
  J->>D: verdict ACCEPTED
  D--)J: signal: verdict
  J-->>P: ACCEPTED
```

## A runner falls silent

```mermaid
sequenceDiagram
  participant A as Agent 1
  participant J as judge-service
  participant B as Agent 2
  A->>J: claim
  J-->>A: task 7, attempt 1, lease 15 s
  Note over A: machine hangs, no heartbeat
  J->>J: sweep finds the lease run out, task back in the queue with its old tag
  B->>J: claim
  J-->>B: task 7, attempt 2
  Note over A: wakes up
  A->>J: result of task 7, attempt 1
  J-->>A: 409 stale-attempt
  B->>J: result of task 7, attempt 2
  J-->>B: 204
```

Without the attempt number the late result would be taken, and the submission could get its results from two different runs. The number is the fence.

## Inside the sandbox: one test

```mermaid
sequenceDiagram
  participant A as Agent
  participant S as Supervisor
  participant L as Launcher
  participant K as Kernel
  participant P as Program, user 20101
  A->>S: RUN limits, input
  S->>L: start
  L->>K: limits: processor, tasks, files, addresses
  L->>P: change user, drop every right, clear environment, exec
  S->>P: input on standard input
  loop every 15 ms
    S->>K: tasks, memory and time of user 20101
  end
  P->>S: output, counted while it is read
  P-->>L: ends
  S->>K: kill everything of user 20101
  S-->>A: facts: stop reason, exit code, time, memory, output
  A->>A: compare with the expected answer
```

The last kill also happens after a normal end. A program may have left a child behind, and the next submission must not find it.
