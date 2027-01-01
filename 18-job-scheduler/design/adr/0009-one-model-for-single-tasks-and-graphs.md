# 0009 Every job is a graph, and counters in the database drive it

## Context

Some jobs are one task. Others are "extract, then clean and count side by side, then report". When two parents finish at the same moment, on different workers, exactly one of them must start the child.

## Options

| Option | Good | Cost |
|---|---|---|
| Single tasks only; users chain jobs by time ("the report starts at three, clean should be done by then") | simple | breaks on the day on which cleaning is slow |
| A separate workflow engine on top | clean separation | two sets of states, retries and screens |
| Durable code: the workflow is a program whose steps are replayed | loops, conditions, waiting for people | a large machine; every worker needs its library |
| **Each task counts what it still waits for** | **one model; the graph is data** | no loops or conditions; the graph is fixed when the run starts |

## Decision

A run always has a list of tasks, and a plain job has one. `waiting_on` starts with the number of parents. When a task succeeds, one update lowers the counter of its children, and the one that reaches zero becomes `READY`. The transaction first locks
the row of the run, so parents that finish together are handled one after the other.

When a task fails for good, everything that depends on it becomes `UPSTREAM_FAILED`. Branches that do not depend on it go on. The graph is checked for cycles when the job is defined, and the answer names the cycle.

## Consequences

- A plain job costs two inserted rows instead of one. That is the price of having one path through the code.
- Locks are always taken in the order run, then task. A test ends, cancels and reaps the same runs at the same time and must neither deadlock nor leave anything open.
- The run copies the tasks when it fires. Changing a job never changes a run that is under way.
- Tasks do not pass data to each other. They agree on a place, for example an object named after the run.

## When to choose differently

For processes that live for weeks and wait for people, with conditions and compensation, use an engine for durable execution.
